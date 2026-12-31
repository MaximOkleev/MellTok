"""Cold-consistent backup of a named-volume cloud Compose project.

Only explicit project-scoped containers/volumes are touched. This is an offline
maintenance window, not a live PostgreSQL filesystem copy.
"""
import argparse
from contextlib import contextmanager, closing
from datetime import datetime, timezone
import hashlib
import inspect
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import signal
import sqlite3
import subprocess
import sys
import tarfile
import tempfile
import time
import uuid

import recovery as r

ROOT = Path(__file__).resolve().parents[1]
GIB = 1024**3
FILES = ("database.dump", "files.tar.gz", "manifest.json")
PENDING = """
select row_to_json(m) from (
 select id::text, extension, size_bytes as size, digest as hash
 from manual_uploads where status in ('QUEUED','SCANNING') order by id
) m
"""
WRITERS = ("telegram-importer", "backend")
HELPER = "python:3.12.16-slim"
LABEL = "com.docker.compose.project"

def require(ok, message):
    if not ok:
        raise ValueError(message)

def run(*args, **kwargs):
    return subprocess.run(list(args), check=True, **kwargs)

def docker(*args, **kwargs):
    return run("docker", *args, **kwargs)

def output(*args):
    return docker(*args, stdout=subprocess.PIPE).stdout.decode("utf8").strip()

def atomic_json(path, value):
    tmp = path.with_name(path.name + "." + secrets.token_hex(4))
    with tmp.open("x", encoding="utf8") as file:
        json.dump(value, file, indent=2)
        file.flush()
        os.fsync(file.fileno())
    tmp.replace(path)
    if os.name!="nt":
        fd=os.open(path.parent,os.O_RDONLY|os.O_DIRECTORY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)

def handoff_private_output(path):
    if "MELLTOK_SNAPSHOT_UID" not in os.environ:
        return
    uid = int(os.environ["MELLTOK_SNAPSHOT_UID"])
    gid = int(os.environ["MELLTOK_SNAPSHOT_GID"])
    # The helper deliberately has CHOWN/DAC_OVERRIDE, not FOWNER. Set the
    # private mode while it still owns the file, then hand over ownership.
    path.chmod(0o600)
    os.chown(path, uid, gid)

def private_dir(path, create=False):
    path = path.absolute()
    if create:
        path.mkdir(mode=0o700, parents=True, exist_ok=True)
    require(path.is_dir() and path.resolve() == path, "Unsafe or absent directory")
    r.private(path)
    return path

@contextmanager
def lock(state):
    path = state / "backup.lock"
    require(not path.is_symlink(), "Unsafe lock")
    with path.open("a+b") as file:
        if os.name == "nt":
            import msvcrt
            file.seek(0)
            if path.stat().st_size == 0:
                file.write(b"\0")
                file.flush()
            file.seek(0)
            try:
                msvcrt.locking(file.fileno(), msvcrt.LK_NBLCK, 1)
            except OSError as exc:
                raise ValueError("Backup is already running") from exc
        else:
            import fcntl
            try:
                fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError as exc:
                raise ValueError("Backup is already running") from exc
        yield

class Project:
    def __init__(self, project, env_file, compose_files, helper=HELPER):
        require(re.fullmatch(r"[a-z0-9][a-z0-9_-]+", project), "Explicit Compose project required")
        self.name, self.helper = project, helper
        self.command = ["compose", "--env-file", str(env_file.resolve()), "-p", project]
        for path in compose_files:
            self.command += ["-f", str(path.resolve())]
        config = json.loads(output(*self.command, "--profile", "*", "config", "--format", "json"))
        require(config["name"] == project and {"postgres", "backend"} <= config["services"].keys(),
                "Wrong Compose project")
        self.volumes = {}
        for role in ("media_data", "importer_data", "maintenance_data", "search_index"):
            name = config["volumes"][role]["name"]
            require(name == f"{project}_{role}", "Refusing external or shared volume")
            self.volumes[role] = name
        self.services = config["services"]

    def volume(self, role, optional=False):
        name = self.volumes[role]
        probe = subprocess.run(["docker", "volume", "inspect", "-f", "{{json .Labels}}", name],
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        if probe.returncode and optional:
            return None
        require(probe.returncode == 0, "Expected project volume is absent")
        labels = json.loads(probe.stdout)
        require(labels and labels.get(LABEL) == self.name and
                labels.get("com.docker.compose.volume") == role, "Unexpected volume owner")
        return name

    def cid(self, service, *, optional=False, running=False):
        ids = output(*self.command, "ps", "-a", "-q", service).splitlines()
        if not ids and optional:
            return None
        require(len(ids) == 1, "Expected exactly one service container")
        cid = ids[0]
        self.check(cid, service)
        if running and output("inspect", "-f", "{{.State.Running}}", cid) != "true":
            return None
        return cid

    def check(self, cid, service):
        require(re.fullmatch(r"[a-f0-9]{12,64}", cid), "Invalid container id")
        labels = json.loads(output("inspect", "-f", "{{json .Config.Labels}}", cid))
        require(labels.get(LABEL) == self.name and labels.get("com.docker.compose.service") == service,
                "Container is outside selected project")

    def check_no_writers(self, *volumes):
        for name in filter(None,volumes):
            for cid in output("ps","-q","--filter","volume="+name).splitlines():
                mounts=json.loads(output("inspect","-f","{{json .Mounts}}",cid))
                require(not any(m.get("Name")==name and m.get("RW") for m in mounts),
                        "A running container still has writable media or journal access")

    def pg(self, command, **kwargs):
        cid = self.cid("postgres", running=True)
        require(cid, "PostgreSQL is unavailable")
        return docker("exec", "-i", cid, "sh", "-ec",
                      'exec ' + command + ' -U "$POSTGRES_USER" -d "$POSTGRES_DB"', **kwargs)

    def query(self, sql):
        return self.pg("psql -XqAt -v ON_ERROR_STOP=1", input=sql.encode(), stdout=subprocess.PIPE).stdout.decode("utf8").strip()

    def helper_run(self, args, mounts, *, stdout=None, script="cloud_backup.py"):
        require(script in ("cloud_backup.py","cloud_integrity.py"),"Unexpected helper script")
        cmd = ["run", "--rm", "--pull=never", "--network", "none", "--read-only",
               "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
               "--memory", "256m", "--memory-swap", "256m", "--cpus", "0.5",
               "--pids-limit", "32", "--tmpfs", "/tmp:size=32m,nosuid,nodev",
               "--mount", f"type=bind,src={ROOT / 'scripts'},dst=/scripts,readonly"]
        # A non-root Linux CLI user may be in the Docker group and own a
        # 0700 output. Only these private, explicitly mounted paths are visible
        # to the isolated helper; give it just the permissions needed to write
        # the snapshot and hand ownership back to that user.
        if os.name!="nt" and os.geteuid()!=0:
            cmd += ["--cap-add","DAC_OVERRIDE","--cap-add","CHOWN",
                    "-e",f"MELLTOK_SNAPSHOT_UID={os.geteuid()}","-e",f"MELLTOK_SNAPSHOT_GID={os.getegid()}"]
        for kind, source, target, read_only in mounts:
            require("," not in str(source), "Unsupported mount path")
            cmd += ["--mount", f"type={kind},src={source},dst={target}" + (",readonly" if read_only else "")]
        return docker(*cmd, "--entrypoint", "python", self.helper, "-B", "/scripts/" + script,
                      *args, stdout=stdout)

    def resume(self, state):
        marker = state / "paused.json"
        if not marker.exists():
            return
        try:
            self._resume(marker)
        except BaseException:
            atomic_json(state/"recovery.json", {"project": self.name, "error": "Writer recovery failed",
                                                 "checked": datetime.now(timezone.utc).isoformat()})
            raise
        (state/"recovery.json").unlink(missing_ok=True)
        marker.unlink()

    def _resume(self, marker):
        require(not marker.is_symlink(), "Invalid pause marker")
        data = json.loads(marker.read_text(encoding="utf8"))
        require(data["project"] == self.name, "Pause marker belongs to another project")
        rows = data["containers"]
        require([name for name, _ in rows] in (["backend"], list(WRITERS)), "Invalid writer marker")
        # Validate the complete set before starting even one service.
        for service, cid in rows:
            require(re.fullmatch(r"[a-f0-9]{64}", cid) and self.cid(service) == cid,
                    "Paused container changed; operator review required")
            self.check(cid, service)
        for service, cid in reversed(rows):
            if output("inspect", "-f", "{{.State.Running}}", cid) != "true":
                docker("start", cid, stdout=subprocess.DEVNULL)
            if service == "backend":
                for _ in range(90):
                    status = output("inspect", "-f", "{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}", cid)
                    if status == "healthy":
                        break
                    time.sleep(2)
                else:
                    raise ValueError("Backend did not recover; pause marker retained")
            require(output("inspect", "-f", "{{.State.Running}}", cid) == "true", "Writer did not start")

    @contextmanager
    def paused(self, state, *, repair_import=False):
        # Exclude active import first; backend drains on graceful stop. A racing
        # import can still make the frozen journal busy: payload then fails closed.
        active = []
        for service in WRITERS:
            if service not in self.services:
                continue
            cid = self.cid(service, optional=True, running=True)
            if cid:
                if service == "telegram-importer":
                    code = ("import os,sqlite3,pathlib,time\n" + inspect.getsource(r.import_lock_state) +
                            "\np=pathlib.Path(os.environ['DATA_DIR'])/'import_state.sqlite3'\n"
                            "c=sqlite3.connect(p.resolve().as_uri()+'?mode=ro',uri=True)\n"
                            + ("assert import_lock_state(c) != 'active'\n" if repair_import else
                               "assert import_lock_state(c) == 'idle'\n"
                               "assert not c.execute(\"SELECT 1 FROM import_jobs WHERE status IN ('DOWNLOADING','PROCESSING')\").fetchone()\n"))
                    docker("exec", cid, "python", "-B", "-c", code, stdout=subprocess.DEVNULL)
                active.append((service, cid))
        require(any(s == "backend" for s, _ in active), "Backend must be running before backup")
        atomic_json(state / "paused.json", {"project": self.name, "containers": active})
        try:
            for _, cid in active:
                docker("stop", "-t", "45", cid, stdout=subprocess.DEVNULL)
            require(all(output("inspect", "-f", "{{.State.Running}}", cid) == "false" for _, cid in active),
                    "A writer is still running")
            yield
        finally:
            self.resume(state)

    def report(self, state, ok, detail):
        path = state / "status.json"
        previous = json.loads(path.read_text(encoding="utf8")) if path.exists() else {}
        now = datetime.now(timezone.utc).isoformat()
        data = {"checked": now, "success": now if ok else previous.get("success", ""),
                "error": "" if ok else "cloud backup failed", "details": detail}
        atomic_json(path, data)
        # Backend sees only the sanitized status, never the archive or keys.
        folder = state / "report"
        folder.mkdir(exist_ok=True)
        (folder / "backup.properties").write_text("".join(f"{k}={v}\n" for k,v in data.items()), encoding="utf8")
        try:
            self.helper_run(["report"], [("bind", folder, "/report", True),
                                        ("volume", self.volume("maintenance_data"), "/maintenance", False)])
        except Exception:
            print("Backup status saved locally; cannot publish diagnostics.", file=sys.stderr)

def rows(value):
    return [json.loads(line) for line in value.splitlines() if line]

def pending_files(media, pending, known):
    result = []
    for item in pending:
        ident = str(uuid.UUID(item["id"]))
        require(ident == item["id"] and item["extension"] in ("mp4","m4v","mov","mkv","avi","webm"), "Invalid pending upload")
        staged = media / f".manual-{ident}.pending"
        final = media / f"upload_{ident}.{item['extension']}"
        candidates = [p for p in (staged, final) if p.exists() or p.is_symlink()]
        require(len(candidates) == 1 and candidates[0] not in known, "Inconsistent queued upload")
        path = candidates[0]
        r.check_hash(path, item["hash"])
        require(path.stat().st_size == item["size"], "Queued upload size mismatch")
        result.append(path)
    return result

def empty_state(path):
    # No importer volume exists in the four-service profile. Only an empty
    # journal is allowed when the catalog contains no Telegram receipt.
    with closing(sqlite3.connect(path)) as db:
        db.executescript("""
        CREATE TABLE imported_messages(message_id INTEGER PRIMARY KEY,file_name TEXT NOT NULL,imported_at TEXT DEFAULT CURRENT_TIMESTAMP);
        CREATE TABLE import_jobs(message_id INTEGER PRIMARY KEY,status TEXT NOT NULL,file_name TEXT,file_hash TEXT,size_bytes INTEGER,attempts INTEGER NOT NULL DEFAULT 0,last_error TEXT,updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP);
        CREATE INDEX idx_import_jobs_status ON import_jobs(status,updated_at);
        CREATE TABLE paused_imports(message_id INTEGER PRIMARY KEY,required_bytes INTEGER NOT NULL,reason TEXT NOT NULL);
        CREATE TABLE import_lock(id INTEGER PRIMARY KEY CHECK(id=1),locked INTEGER NOT NULL DEFAULT 0,locked_at REAL);
        INSERT INTO import_lock(id,locked) VALUES(1,0);
        """)

def payload(source, folder, *, reserve=5*GIB):
    meta = json.loads((folder / "source.json").read_text(encoding="utf8"))
    videos, pending = meta["videos"], meta["pending"]
    deletions = r.metadata_deletions(meta)
    state = folder / r.STATE.name
    original = source / r.STATE
    if original.is_file():
        require(not original.is_symlink(), "Unsafe import journal")
        with r.stable_readonly(original) as db, closing(sqlite3.connect(state)) as dest:
            db.backup(dest)
            dest.execute("PRAGMA journal_mode=DELETE")
    else:
        require(not deletions and not any(v["message"] is not None for v in videos), "Missing Telegram journal")
        empty_state(state)
    media = source / r.MEDIA
    ready = r.check_state(state, videos, media, deletions=deletions)
    files = r.check_media(source, videos)
    files.update(pending_files(media, pending, files))
    size = sum(p.stat().st_size for p in files) + state.stat().st_size
    require(shutil.disk_usage(folder).free >= reserve + size + 64*1024**2, "Insufficient backup storage")
    with tarfile.open(folder / r.ARCHIVE, "x:gz", compresslevel=1) as tar:
        tar.add(state, arcname=r.STATE.as_posix(), recursive=False)
        for p in sorted(files):
            tar.add(p, arcname=p.relative_to(source).as_posix(), recursive=False)
    state.unlink()
    (folder / "source.json").unlink()
    manifest = dict(format="melltok-1", profile="cloud", schema=meta["schema"], source_project=meta["project"],
                    utc=datetime.now(timezone.utc).isoformat(), videos=len(videos), jobs=ready,
                    pending=len(pending), sha256={name: r.checksum(folder/name) for name in (r.DUMP, r.ARCHIVE)})
    atomic_json(folder / "manifest.json", manifest)
    r.verify(folder)
    for name in (r.ARCHIVE,"manifest.json"):
        handoff_private_output(folder/name)

def marker_directory(path, project):
    path = private_dir(path)
    require((path/".melltok-backup-target").is_file() and not (path/".melltok-backup-target").is_symlink() and
            (path/".melltok-backup-target").read_text(encoding="utf8").strip() == project,
            "Backup destination is not the selected mounted target")
    return path

def exact_snapshot(folder):
    require(folder.resolve() == folder.absolute() and
            {p.name for p in folder.iterdir()} == set(FILES) and
            all(p.is_file() and not p.is_symlink() for p in folder.iterdir()), "Unexpected snapshot content")
    r.verify(folder)

def gpg_path(gpg, path):
    # Git for Windows bundles an MSYS GnuPG build, whose paths use /c/...;
    # normal Linux GnuPG and native Windows builds use native paths.
    path = path.resolve()
    if os.name == "nt" and "/git/usr/bin/" in str(gpg).replace("\\","/").lower():
        return "/" + path.drive[0].lower() + path.as_posix()[2:]
    return str(path)

def encrypt_snapshot(folder, archive, gpg, home, recipient):
    exact_snapshot(folder)
    require(re.fullmatch(r"[0-9A-Fa-f]{40,64}", recipient), "Use exact recipient fingerprint")
    require(not archive.exists(), "Use a fresh archive")
    total = sum((folder/n).stat().st_size for n in FILES)
    require(shutil.disk_usage(archive.parent).free >= total + 64*1024**2 + 5*GIB, "Insufficient archive space")
    temp = archive.with_name("." + archive.name + "." + secrets.token_hex(4))
    cmd = [gpg, "--homedir", gpg_path(gpg,home), "--batch", "--no-tty", "--trust-model", "always",
           "--recipient", recipient, "--compress-algo", "none", "--output", gpg_path(gpg,temp), "--encrypt"]
    try:
        proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            with tarfile.open(fileobj=proc.stdin, mode="w|") as tar:
                for n in FILES:
                    tar.add(folder/n, arcname=n, recursive=False)
            proc.stdin.close()
            proc.stderr.read()
            require(proc.wait() == 0, "Encryption failed")
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
        require(temp.is_file() and temp.stat().st_size > 0, "Encrypted archive missing")
        temp.rename(archive)
        atomic_json(archive.with_suffix(".gpg.json"), {"sha256": r.checksum(archive)})
    finally:
        if temp.exists():
            temp.unlink()

def decrypt_snapshot(archive, target, gpg, home):
    require(archive.is_file() and not archive.is_symlink(), "Encrypted archive missing")
    sidecar = archive.with_suffix(".gpg.json")
    if sidecar.exists():
        r.check_hash(archive, json.loads(sidecar.read_text(encoding="utf8"))["sha256"])
    proc = subprocess.Popen([gpg, "--homedir", gpg_path(gpg,home), "--batch", "--no-tty", "--decrypt", gpg_path(gpg,archive)],
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    try:
        seen = set()
        left = shutil.disk_usage(target).free - 5*GIB
        with tarfile.open(fileobj=proc.stdout, mode="r|") as tar:
            for member in tar:
                require(member.isfile() and member.name in FILES and member.name not in seen,
                        "Unsafe encrypted archive contents")
                left -= member.size
                require(left >= 0, "Insufficient restore space")
                seen.add(member.name)
                with tar.extractfile(member) as src, (target/member.name).open("xb") as dst:
                    shutil.copyfileobj(src, dst)
        # Read until the authenticated encryption process validates the entire stream.
        require(not proc.stdout.read(4096).strip(b"\0"), "Unexpected trailing bytes")
        while proc.stdout.read(65536):
            pass
        require(proc.wait() == 0 and seen == set(FILES), "Decryption or archive validation failed")
        exact_snapshot(target)
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()

def rotate(root, archives, days):
    candidates = sorted((p for p in root.iterdir() if re.fullmatch(r"auto-\d{8}-\d{6}-[0-9a-f]{8}",p.name)
                         and p.is_dir() and p.resolve()==p), reverse=True)
    if len(candidates) < 2:
        require(not any(root.glob(".rotating-auto-*")), "Insufficient protected snapshots for cleanup")
        return
    for p in candidates[:2]:
        exact_snapshot(p)
        archive = archives/(p.name+".gpg")
        meta = json.loads(archive.with_suffix(".gpg.json").read_text(encoding="utf8"))
        r.check_hash(archive, meta["sha256"])
    # Encrypted independent archives are NEVER pruned automatically; only
    # local plaintext copies, after verifying the two newest and their ciphertext.
    # Only resume a partially deleted directory after verifying both newer copies.
    # An interrupted unlink must not turn a partial folder into a backup candidate.
    for p in candidates[2:]:
        if (p/"manifest.json").stat().st_mtime < time.time()-days*86400:
            exact_snapshot(p)
            pending = root/(".rotating-"+p.name)
            require(not pending.exists() and not pending.is_symlink(), "Rotation conflict")
            p.rename(pending)
    for p in root.glob(".rotating-auto-*"):
        name = p.name.removeprefix(".rotating-")
        require(re.fullmatch(r"auto-\d{8}-\d{6}-[0-9a-f]{8}", name) and name < candidates[1].name
                and p.resolve()==p and p.is_dir(), "Unexpected rotation target")
        files = list(p.iterdir())
        require(all(f.name in FILES and f.is_file() and not f.is_symlink() for f in files),
                "Unexpected partial snapshot content")
        for f in files:
            f.unlink()
        p.rmdir()

def read_report(path):
    return json.loads(path.read_text(encoding="utf8")) if path.exists() else {}


def daily_action(state, now):
    """UTC 03:15–04:14. A failed/interrupted run can retry at most every 15 minutes."""
    now = now.astimezone(timezone.utc)
    if not 3*60+15 <= now.hour*60 + now.minute < 4*60+15:
        return None
    status = read_report(state/"status.json")
    today = now.date().isoformat()
    done = status.get("success", "")[:10] == today
    if done and not (state/"rotation.json").exists():
        return None
    previous = read_report(state/"daily.json")
    if previous:
        elapsed = (now-datetime.fromisoformat(previous["started"])).total_seconds()
        if elapsed < 900:
            return None
    return "rotate" if done else "backup"


def rotate_checked(state, root, archives, retention):
    # A lingering marker also catches process death between successful backup and cleanup.
    path = state/"rotation.json"
    atomic_json(path, {"started": datetime.now(timezone.utc).isoformat(), "pending": True})
    try:
        rotate(root, archives, retention)
    except BaseException:
        atomic_json(path, {"error": "Snapshot rotation failed", "checked": datetime.now(timezone.utc).isoformat()})
        raise
    path.unlink()


def backup(project, state, root, archives, gpg, home, recipient, *, retention=14, daily=False):
    with lock(state):
        project.resume(state)
        now = datetime.now(timezone.utc)
        action = daily_action(state, now) if daily else "backup"
        if not action:
            return None
        if daily:
            atomic_json(state/"daily.json", {"started": now.isoformat()})
        try:
            root = marker_directory(root, project.name)
            archives = marker_directory(archives, project.name)
            require(root != archives and not root.is_relative_to(archives) and not archives.is_relative_to(root),
                    "Use separate snapshot and encrypted archive directories")
        except BaseException:
            if action == "backup":
                project.report(state, False, "Backup storage unavailable")
            raise
        if action == "rotate":
            rotate_checked(state, root, archives, retention)
            return None
        name = "auto-" + time.strftime("%Y%m%d-%H%M%S-",time.gmtime()) + secrets.token_hex(4)
        start = time.monotonic()
        try:
            with tempfile.TemporaryDirectory(dir=root,prefix=".snapshot-") as tmp:
                folder = private_dir(Path(tmp))
                media = project.volume("media_data")
                importer = project.volume("importer_data", optional=True)
                with project.paused(state):
                    project.check_no_writers(media,importer)
                    schema = project.query(r.SCHEMA)
                    videos = rows(project.query(r.CATALOG))
                    pending = rows(project.query(PENDING))
                    deletions = r.deletion_receipts(project.query,schema)
                    required = int(project.query("select pg_database_size(current_database())"))
                    require(shutil.disk_usage(folder).free > required + 5*GIB, "Insufficient dump space")
                    with (folder/r.DUMP).open("xb") as out:
                        project.pg("pg_dump -Fc --no-acl --no-owner --exclude-table-data=public.user_sessions", stdout=out)
                    atomic_json(folder/"source.json",dict(schema=schema,videos=videos,pending=pending,project=project.name,deletions=deletions))
                    mounts = [("volume",media,"/source/storage/videos",True),("bind",folder,"/output",False)]
                    if importer:
                        mounts.append(("volume",importer,"/source/telegram-importer/data",True))
                    project.helper_run(["payload"],mounts)
                    project.check_no_writers(media,importer)
                    require(project.query(r.SCHEMA)==schema and rows(project.query(r.CATALOG))==videos
                            and rows(project.query(PENDING))==pending
                            and r.deletion_receipts(project.query,schema)==deletions, "Catalog changed while writers were paused")
                exact_snapshot(folder)
                encrypt_snapshot(folder,archives/(name+".gpg"),gpg,home,recipient)
                target = root/name
                folder.rename(target)
            r.check_hash(archives/(name+".gpg"), read_report(archives/(name+".gpg.json"))["sha256"])
        except BaseException:
            project.report(state,False,"Retry after checking storage, journal and encryption")
            raise
        atomic_json(state/"rotation.json", {"started": datetime.now(timezone.utc).isoformat(), "pending": True})
        project.report(state,True,f"V{schema}, {len(videos)} videos, {len(pending)} queued uploads; encrypted checksum verified")
        rotate_checked(state, root, archives, retention)
        print(f"Backup complete in {time.monotonic()-start:.1f}s",flush=True)
        return target

def restore_verify(folder, *, test_user=False):
    exact_snapshot(folder)
    started = time.monotonic()
    with tempfile.TemporaryDirectory(dir=folder.parent,prefix=".recover-") as tmp:
        target = private_dir(Path(tmp))
        r.unpack(folder/r.ARCHIVE,target,allow_pending=True)
        with r.temporary_postgres() as database:
            r.import_database(folder/r.DUMP,database)
            videos = r.catalog(database)
            pending = rows(r.query(PENDING,database))
            files = r.check_media(target,videos)
            files.update(pending_files(target/r.MEDIA,pending,files))
            schema = r.query(r.SCHEMA,database)
            deletions = r.deletion_receipts(lambda sql: r.query(sql,database),schema)
            ready = r.check_state(target/r.STATE,videos,target/r.MEDIA,deletions=deletions)
            actual = {p for p in (target/r.MEDIA).iterdir() if p.is_file()} if (target/r.MEDIA).exists() else set()
            require(actual == files,"Unexpected recovered media")
            manifest = json.loads((folder/"manifest.json").read_text(encoding="utf8"))
            require(r.query(r.SCHEMA,database)==manifest["schema"] and
                    (len(videos),ready,len(pending))==(manifest["videos"],manifest["jobs"],manifest["pending"]),
                    "Recovered catalogue differs from manifest")
            require(r.query("select count(*) from user_sessions",database)=="0","Session rows restored")
            if test_user:
                r.test_account(database)
    print(f"Independent restore verified in {time.monotonic()-started:.1f}s",flush=True)

def restore_to_empty(project, folder):
    """Populate only a new stopped Compose project; never overwrite existing data."""
    exact_snapshot(folder)
    manifest = json.loads((folder/"manifest.json").read_text(encoding="utf8"))
    require(project.name != manifest["source_project"], "Restore requires a distinct project")
    ids = output(*project.command,"ps","--status","running","-q").splitlines()
    pg = project.cid("postgres",running=True)
    require(pg and ids == [pg], "Only a fresh PostgreSQL container may be running")
    require(project.query("select count(*) from pg_tables where schemaname='public'")=="0",
            "Destination database is not empty")
    media = project.volume("media_data")
    importer = project.volume("importer_data")
    project.check_no_writers(media,importer)
    with tempfile.TemporaryDirectory(dir=folder.parent,prefix=".restore-volume-") as tmp:
        target = private_dir(Path(tmp))
        r.unpack(folder/r.ARCHIVE,target,allow_pending=True)
        (target/r.MEDIA).mkdir(parents=True,exist_ok=True)
        # Preflight both volume mounts in one process before copying a byte.
        project.helper_run(["restore-volumes"],[("bind",target,"/recovered",True),
                           ("volume",media,"/target/storage/videos",False),
                           ("volume",importer,"/target/telegram-importer/data",False)])
        with (folder/r.DUMP).open("rb") as stream:
            project.pg("pg_restore --single-transaction --no-owner --no-privileges",stdin=stream)
        require(project.query(r.SCHEMA)==manifest["schema"] and
                project.query("select count(*) from user_sessions")=="0", "Restore verification failed")
        # No backend has started at this point; caller must select and check it.
    print("Restored into the separate inactive project. Start its backend only after review.",flush=True)

def restore_volumes(source, target):
    media = target/r.MEDIA
    state = (target/r.STATE).parent
    require(media.is_dir() and state.is_dir() and not any(media.iterdir()) and not any(state.iterdir()),
            "Restore volumes are not empty")
    for p in (source/r.MEDIA).iterdir():
        require(p.is_file() and not p.is_symlink(), "Unexpected recovery data")
        shutil.copyfile(p,media/p.name)
    shutil.copyfile(source/r.STATE,target/r.STATE)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest="action",required=True)
    for action in ("backup","resume","restore-empty","rotate-only"):
        p=sub.add_parser(action)
        p.add_argument("--project",required=True)
        p.add_argument("--env-file",required=True,type=Path)
        p.add_argument("--compose-file",type=Path,action="append")
        p.add_argument("--state-dir",required=True,type=Path)
        p.add_argument("--helper-image",default=HELPER)
        if action in ("backup","rotate-only"):
            p.add_argument("--snapshot-dir",required=True,type=Path)
            p.add_argument("--archive-dir",required=True,type=Path)
            p.add_argument("--retention",type=int,choices=range(1,3651),default=14)
        if action=="backup":
            p.add_argument("--gpg-home",required=True,type=Path)
            p.add_argument("--recipient",required=True)
            p.add_argument("--gpg",default="gpg")
            p.add_argument("--daily",action="store_true")
        if action=="restore-empty":
            p.add_argument("archive",type=Path)
            p.add_argument("--work-dir",required=True,type=Path)
            p.add_argument("--gpg-home",required=True,type=Path)
            p.add_argument("--gpg",default="gpg")
    recover=sub.add_parser("verify-encrypted")
    recover.add_argument("archive",type=Path)
    recover.add_argument("--work-dir",required=True,type=Path)
    recover.add_argument("--gpg-home",required=True,type=Path)
    recover.add_argument("--gpg",default="gpg")
    recover.add_argument("--test-account",action="store_true")
    sub.add_parser("payload")
    sub.add_parser("report")
    sub.add_parser("restore-volumes")
    args=parser.parse_args()
    if args.action=="payload":
        payload(Path("/source"),Path("/output"))
    elif args.action=="restore-volumes":
        restore_volumes(Path("/recovered"),Path("/target"))
    elif args.action=="report":
        target=Path("/maintenance/backup.properties")
        temp=target.with_name(".backup."+secrets.token_hex(4))
        shutil.copyfile("/report/backup.properties",temp)
        temp.replace(target)
    elif args.action=="verify-encrypted":
        work=private_dir(args.work_dir)
        with tempfile.TemporaryDirectory(dir=work,prefix=".decrypted-") as tmp:
            target=private_dir(Path(tmp))
            decrypt_snapshot(args.archive,target,args.gpg,args.gpg_home)
            restore_verify(target,test_user=args.test_account)
    else:
        state=private_dir(args.state_dir,create=True)
        if args.action=="rotate-only":
            with lock(state):
                require((state/"rotation.json").is_file(), "No pending rotation")
                root=marker_directory(args.snapshot_dir,args.project)
                archives=marker_directory(args.archive_dir,args.project)
                require(not root.is_relative_to(archives) and not archives.is_relative_to(root),
                        "Use separate snapshot and encrypted archive directories")
                rotate_checked(state,root,archives,args.retention)
            return
        try:
            project=Project(args.project,args.env_file,args.compose_file or
                            [ROOT/"docker-compose.cloud.yml",ROOT/"docker-compose.cloud-budget.yml"],args.helper_image)
        except Exception:
            if args.action=="resume" and (state/"paused.json").exists():
                atomic_json(state/"recovery.json", {"project":args.project,"error":"Recovery preflight failed",
                                                    "checked":datetime.now(timezone.utc).isoformat()})
            raise
        if args.action=="resume":
            with lock(state):
                project.resume(state)
        elif args.action=="restore-empty":
            with lock(state), tempfile.TemporaryDirectory(dir=private_dir(args.work_dir),prefix=".decrypted-") as tmp:
                target=private_dir(Path(tmp))
                decrypt_snapshot(args.archive,target,args.gpg,args.gpg_home)
                restore_verify(target)
                restore_to_empty(project,target)
        else:
            backup(project,state,args.snapshot_dir,args.archive_dir,args.gpg,args.gpg_home,args.recipient,retention=args.retention,daily=args.daily)

if __name__=="__main__":
    def stop(signum, frame):
        raise SystemExit("Stopped by signal; resuming paused writers")
    signal.signal(signal.SIGTERM,stop)
    try:
        main()
    except (OSError,ValueError,KeyError,sqlite3.Error,tarfile.TarError,subprocess.SubprocessError) as error:
        print("Cloud backup stopped: "+type(error).__name__,file=sys.stderr)
        sys.exit(1)
