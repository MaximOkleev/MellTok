"""MellTok backups. Never restore into the running application or start an importer."""
import argparse
from contextlib import closing, contextmanager
from datetime import datetime, timezone
import hashlib
import functools
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import sqlite3
import subprocess
import sys
import tarfile
import tempfile
import time

# pythonw has no console for its children to inherit. Keep manual CLI runs unchanged.
CHILD_FLAGS = subprocess.CREATE_NO_WINDOW if os.name == 'nt' and Path(sys.executable).name.lower() == 'pythonw.exe' else 0

ROOT = Path(__file__).resolve().parents[1]
BACKUPS = ROOT / "backups"
MEDIA = Path("storage/videos")
STATE = Path("telegram-importer/data/import_state.sqlite3")
ARCHIVE = "files.tar.gz"
DUMP = "database.dump"
SCHEMA = "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1"
CATALOG = """
    SELECT row_to_json(v) FROM (
        SELECT id, stored_file_name AS name, file_hash AS hash, size_bytes AS size,
               preview_file_name AS preview, thumbnail_sheet_file_name AS sheet,
               telegram_message_id AS message
        FROM videos WHERE status <> 'DELETED' ORDER BY id
    ) v
"""


def require(condition, message):
    if not condition:
        raise ValueError(message)


def private(folder):
    """Protect backup material before writing the first byte."""
    require(not folder.is_symlink() and not getattr(folder, "is_junction", lambda: False)(), "Unsafe folder")
    if os.name == "nt":
        sid = subprocess.check_output(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                                       "[System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value"],
                                      text=True, creationflags=CHILD_FLAGS).strip()
        require(re.fullmatch(r"S-1-[0-9-]+", sid), "Cannot determine current user")
        subprocess.run(["icacls.exe", str(folder), "/inheritance:r", "/grant:r",
                        f"*{sid}:(OI)(CI)F", "*S-1-5-18:(OI)(CI)F", "*S-1-5-32-544:(OI)(CI)F"],
                       stdout=subprocess.DEVNULL, check=True, creationflags=CHILD_FLAGS)
    else:
        folder.chmod(0o700)


def checksum(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check_hash(path, digest):
    require(path.is_file() and not path.is_symlink() and isinstance(digest, str)
            and re.fullmatch("[a-fA-F0-9]{64}", digest) and checksum(path) == digest.lower(),
            f"Missing or damaged file: {path.name}")


def docker(*args, **kwargs):
    return subprocess.run(["docker", *args], cwd=ROOT, check=True, creationflags=CHILD_FLAGS, **kwargs)


def live(command, **kwargs):
    return docker("compose", "exec", "-T", "postgres", "sh", "-c",
                  'exec ' + command + ' -U "$POSTGRES_USER" -d "$POSTGRES_DB"', **kwargs)


def query(sql, container=None, db="melltok"):
    options = dict(input=sql.encode(), stdout=subprocess.PIPE)
    if container:
        data = docker("exec", "-i", container, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                      "-U", "postgres", "-d", db, **options)
    else:
        data = live("psql -XqAt -v ON_ERROR_STOP=1", **options)
    return data.stdout.decode("utf8").strip()


def catalog(container=None):
    return [json.loads(row) for row in query(CATALOG, container).splitlines()]


DELETION_RECEIPTS = """
    SELECT row_to_json(d) FROM (
        SELECT video_id, message_id AS message, source_chat_id AS source,
               file_name AS name, file_hash AS hash, size_bytes AS size, deleted_at
        FROM telegram_media_receipts WHERE deleted_at IS NOT NULL
        ORDER BY video_id, message_id
    ) d
"""


def deletion_receipts(run_query, schema):
    require(str(schema).isdigit(), "Invalid schema")
    return [json.loads(row) for row in run_query(DELETION_RECEIPTS).splitlines()] if int(schema) >= 32 else None


def deletion_keys(receipts):
    if receipts is None:
        return None  # Only legacy schemas without the ledger may use legacy rules.
    require(isinstance(receipts, list), "Missing deletion evidence")
    keys = set()
    for row in receipts:
        require(type(row["video_id"]) is int and row["video_id"] > 0
                and type(row["message"]) is int and row["message"] > 0
                and isinstance(row["deleted_at"], str) and row["deleted_at"]
                and type(row["size"]) is int and row["size"] > 0
                and isinstance(row["hash"], str) and re.fullmatch("[a-f0-9]{64}", row["hash"]),
                "Invalid deletion evidence")
        keys.add((row["message"], media_name(row["name"]), row["hash"], row["size"]))
    return keys


def metadata_deletions(meta):
    if int(meta["schema"]) >= 32:
        require(isinstance(meta.get("deletions"), list), "Missing deletion evidence in V32 snapshot")
        return meta["deletions"]
    require(meta.get("deletions") is None, "Unexpected legacy deletion evidence")
    return None


def media_name(name):
    require(isinstance(name, str) and re.fullmatch(r"[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,253}", name)
            and not name.endswith(".") and not re.fullmatch(r"(?i)(con|aux|prn|nul|com\d|lpt\d)(\..*)?", name),
            "Unsafe media name")
    return name


def readonly(path):
    return sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True, timeout=5)


@contextmanager
def stable_readonly(path):
    """Read a stable SQLite snapshot even on a truly read-only Docker mount.

    SQLite in WAL mode may need to create -wal/-shm even after clean
    shutdown. Only use immutable access when no sidecar exists, and reject
    any change to the main database or sidecars during this read.
    """
    def fingerprint():
        require(not path.is_symlink() and path.is_file(), "Unsafe SQLite journal")
        require(not any(os.path.lexists(str(path)+suffix) for suffix in ("-wal","-shm","-journal")),
                "SQLite sidecar present; use offline repair rather than ignoring WAL")
        st=path.stat()
        return (st.st_dev,st.st_ino,st.st_size,st.st_mtime_ns,st.st_ctime_ns)
    require(not path.is_symlink() and path.is_file(), "Unsafe SQLite journal")
    db=readonly(path)
    try:
        try:
            db.execute("PRAGMA schema_version").fetchone()
        except sqlite3.OperationalError:
            db.close()
            before=fingerprint()
            db=sqlite3.connect(path.resolve().as_uri()+"?mode=ro&immutable=1",uri=True,timeout=5)
            require(fingerprint()==before,"SQLite changed before immutable read")
            yield db
            require(fingerprint()==before,"SQLite changed during immutable read")
        else:
            before=tuple(db.execute("PRAGMA data_version").fetchone())
            yield db
            require(tuple(db.execute("PRAGMA data_version").fetchone())==before,"SQLite changed during read")
    finally:
        db.close()


def import_lock_state(db, now=None):
    """Classify old and renewable leases without changing the journal."""
    now = time.time() if now is None else now
    columns = {row[1] for row in db.execute("PRAGMA table_info(import_lock)")}
    row = db.execute("SELECT locked" +
                     (", locked_at" if "locked_at" in columns else ", NULL") +
                     (", expires_at" if "expires_at" in columns else ", NULL") +
                     (", owner_token" if "owner_token" in columns else ", NULL") +
                     " FROM import_lock").fetchall()
    if not row:
        # Legacy archival journals can have no lock row. New schemas cannot.
        if "id" in columns:
            raise ValueError("Missing import lock row")
        return "idle"
    if len(row) != 1 or row[0][0] not in (0, 1):
        raise ValueError("Invalid import lock")
    locked, started, expires, owner = row[0]
    if not locked:
        return "idle"
    if owner is not None and expires is None:
        return "active"
    deadline = expires if expires is not None else (started + 7200 if type(started) in (int, float) else None)
    if type(deadline) in (int, float) and 0 <= deadline <= now:
        return "expired"
    return "active"  # Unknown, corrupt or unexpired timestamps fail closed.


def clear_expired_import_lock(db):
    """Caller owns BEGIN IMMEDIATE and has reconciled the frozen journal."""
    if import_lock_state(db) != "expired":
        raise ValueError("No expired import lease to clear")
    columns = {row[1] for row in db.execute("PRAGMA table_info(import_lock)")}
    fields = ["locked=0"] + [f"{name}=NULL" for name in ("locked_at","owner_token","expires_at") if name in columns]
    db.execute("UPDATE import_lock SET " + ",".join(fields) + " WHERE locked=1")


def check_paused(db):
    paused = {row[0] for row in db.execute("SELECT message_id FROM import_jobs WHERE status='PAUSED'")}
    queued = set()
    # Older snapshots predate the pause queue and cannot contain PAUSED jobs.
    if db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='paused_imports'").fetchone():
        for mid, required, reason in db.execute("SELECT message_id,required_bytes,reason FROM paused_imports"):
            require(type(required) is int and required > 0 and reason in ("quota", "disk_reserve"),
                    "Invalid paused import")
            queued.add(mid)
    require(paused == queued, "Inconsistent pause queue")
    return len(paused)


def historical_job(media, mid, name, digest, size, messages, live_ids, live_names, live_hashes, deletions=None):
    # Permanent deletion removes PostgreSQL media but deliberately keeps the
    # Telegram receipt to avoid importing the same message again.
    if (messages.get(mid) != name or mid in live_ids or name in live_names
            or type(size) is not int or size <= 0 or not isinstance(digest, str)
            or not re.fullmatch("[0-9a-f]{64}", digest)):
        return False
    if deletions is None:
        # Legacy archive compatibility; a shared live digest is not proof.
        if digest in live_hashes:
            return False
    elif (mid, name, digest, size) not in deletions:
        return False
    path = media / media_name(name)
    try:
        path.lstat()  # A dangling symlink is not evidence of deletion.
    except FileNotFoundError:
        return True
    return False


def check_state(path, videos, media, *, legacy=False, deletions=None):
    require(not any(media.glob(".conflict-*")), "Unresolved publication conflict; preserve candidates for review")
    with stable_readonly(path) as db:
        require(db.execute("PRAGMA integrity_check").fetchone()[0] == "ok", "Damaged SQLite")
        require(import_lock_state(db) == "idle", "Import is busy or expired; run offline integrity repair")
        require(not db.execute("SELECT 1 FROM import_jobs WHERE status IN ('DOWNLOADING','PROCESSING')").fetchone(),
                "Unfinished import. Retry after the import finishes.")
        paused = check_paused(db)
        ready = {i: (n, h, s) for i, n, h, s in db.execute(
            "SELECT message_id,file_name,file_hash,size_bytes FROM import_jobs WHERE status='READY'")}
        messages = dict(db.execute("SELECT message_id,file_name FROM imported_messages"))
    known = {(v["name"], v["hash"], v["size"]) for v in videos}
    by_content = {(digest, size) for _, digest, size in known}
    live_ids = {v["message"] for v in videos}
    live_names = {v["name"] for v in videos}
    live_hashes = {v["hash"] for v in videos}
    proofs = deletion_keys(deletions)
    duplicates = historical = 0
    for mid, row in ready.items():
        name, digest, size = row
        require(messages.get(mid) == name, "Inconsistent message and job filenames")
        if row not in known:
            if historical_job(media, mid, name, digest, size, messages, live_ids, live_names, live_hashes, proofs):
                historical += 1
                continue
            # V11 archives can contain a separate file for a duplicate message.
            # Accept it only if both that file and its catalog original match.
            require(legacy and (digest, size) in by_content,
                    "Import job does not match the catalog")
            copy = media / media_name(name)
            check_hash(copy, digest)
            require(copy.stat().st_size == size, "Duplicate file size mismatch")
            duplicates += 1
    if duplicates:
        print(f"Verified legacy copies: {duplicates}. Preserved without deduplication.")
    if historical or paused:
        print(f"Historical READY receipts: {historical}, paused imports: {paused}.")
    require(messages.keys() == ready.keys(), "Inconsistent import journal")
    for v in videos:
        if v["message"] is not None:
            require(ready.get(v["message"]) == (v["name"], v["hash"], v["size"]), "Missing import mapping")
    return len(ready)


def check_media(root, videos):
    files = set()
    for v in videos:
        path = root / MEDIA / media_name(v["name"])
        check_hash(path, v["hash"])
        require(path.stat().st_size == v["size"], "Video size mismatch")
        files.add(path)
        for field in ("preview", "sheet"):
            if v[field]:
                image = root / MEDIA / media_name(v[field])
                require(image.is_file() and not image.is_symlink() and image.stat().st_size, "Missing preview")
                files.add(image)
    return files


def snapshot(folder):
    videos = catalog()
    schema = query(SCHEMA)
    deletions = deletion_receipts(query, schema)
    with stable_readonly(ROOT / STATE) as source:
        version = source.execute("PRAGMA data_version").fetchone()
        state = folder / STATE.name
        with closing(sqlite3.connect(state)) as dest:
            source.backup(dest)
            dest.execute("PRAGMA journal_mode=DELETE")
        ready = check_state(state, videos, ROOT / MEDIA, deletions=deletions)
        with (folder / DUMP).open("xb") as f:
            live("pg_dump -Fc --no-acl --exclude-table-data=public.user_sessions", stdout=f)
        files = check_media(ROOT, videos)
        required = sum(path.stat().st_size for path in files) + state.stat().st_size
        require(shutil.disk_usage(folder).free - required > 5 * 1024**3, "Insufficient free space for backup")
        with tarfile.open(folder / ARCHIVE, "x:gz", compresslevel=1) as archive:
            archive.add(state, arcname=STATE.as_posix(), recursive=False)
            for path in sorted(files):
                archive.add(path, arcname=path.relative_to(ROOT).as_posix(), recursive=False)
        # A concurrent import, deletion or preview change invalidates this snapshot.
        # Ordinary playback and preference changes are covered by pg_dump's MVCC snapshot.
        require(source.execute("PRAGMA data_version").fetchone() == version and catalog() == videos
                and query(SCHEMA) == schema and deletion_receipts(query, schema) == deletions,
                "Catalog changed during backup. Retry when idle.")
        state.unlink()
    manifest = dict(format="melltok-1", utc=datetime.now(timezone.utc).isoformat(),
                    schema=schema, videos=len(videos), jobs=ready,
                    sha256={name: checksum(folder / name) for name in (ARCHIVE, DUMP)})
    (folder / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf8")
    print(f"V{schema}: {len(videos)} videos, {ready} ready imports. Telegram credentials excluded.")


def prune(days):
    # Only rotate complete snapshots produced by this scheduler. Leave manual saves alone.
    prefix = re.compile(r"auto-\d{8}-\d{6}-[0-9a-f]{8}")
    candidates = sorted((p for p in BACKUPS.iterdir() if prefix.fullmatch(p.name)
                         and p.is_dir() and p.resolve().parent == BACKUPS.resolve()
                         and not p.is_symlink() and p.resolve() == p.absolute()
                         and {f.name for f in p.iterdir()} == {ARCHIVE, DUMP, "manifest.json"}), reverse=True)
    if len(candidates) <= 2:
        return
    for newer in candidates[:2]:
        verify(newer)
    for path in candidates[2:]:
        marker = path / "manifest.json"
        if marker.stat().st_mtime < time.time() - days * 86400:
            if json.loads(marker.read_text(encoding="utf8")).get("format") != "melltok-1":
                continue
            for name in (DUMP, ARCHIVE, "manifest.json"):
                (path / name).unlink()
            path.rmdir()


def audited(action):
    """Local operation journal. No paths, credentials, exception messages or catalog data."""
    def wrap(operation):
        @functools.wraps(operation)
        def run(*args, **kwargs):
            folder = BACKUPS / ".operations"
            folder.mkdir(mode=0o700, parents=True, exist_ok=True)
            require(folder.resolve() == folder.absolute(), "Invalid operation journal")
            ident = secrets.token_hex(16)

            def event(state):
                record = dict(action=action, state=state, utc=datetime.now(timezone.utc).isoformat())
                with (folder / f"{ident}-{state}.json").open("x", encoding="utf8") as file:
                    json.dump(record, file)

            event("started")
            try:
                result = operation(*args, **kwargs)
            except BaseException:
                event("failed")
                raise
            event("completed")
            return result
        return run
    return wrap


@audited("backup")
def backup(destination, retention, *, defer_prune=False):
    BACKUPS.mkdir(mode=0o700, exist_ok=True)
    label = ("auto-" if retention else "manual-") + time.strftime("%Y%m%d-%H%M%S-") + secrets.token_hex(4)
    target = destination or BACKUPS / label
    require(not target.exists(), "Use a new backup folder")
    with tempfile.TemporaryDirectory(dir=target.parent, prefix=".snapshot-") as tmp:
        staging = Path(tmp)
        private(staging)
        snapshot(staging)
        staging.rename(target)
    print("Backup:", target)
    if retention and not defer_prune:
        prune(retention)
    return target


def verify(folder, override=None, digest=None):
    """Validate every input before creating a restore destination or connecting to Docker."""
    manifest = folder / "manifest.json"
    archive = folder / ARCHIVE
    if manifest.exists():
        metadata = json.loads(manifest.read_text(encoding="utf-8-sig"))
        require(metadata.get("format") == "melltok-1", "Unsupported backup format")
        dump = folder / DUMP
        hashes = metadata["sha256"]
    else:
        # Backups made by the original PowerShell scripts used Format-List.
        dump = folder / "database.sql"
        checks = folder / "checksums.txt"
        text = checks.read_text(encoding="utf-8-sig")
        pairs = re.findall(r"Hash\s*:\s*([\da-fA-F]{64})\s+Path\s*:\s*([^\r\n]+)", text)
        hashes = {re.split(r"[\\/]", path.strip())[-1]: value for value, path in pairs}
    for path in (dump, archive):
        check_hash(path, hashes.get(path.name))
    if override:
        require(override.suffix.lower() == ".dump", "Expected a custom PostgreSQL dump")
        if not digest:
            sidecar = override.with_suffix(".dump.sha256")
            if not sidecar.exists() and override.name == "postgres.dump":
                sidecar = override.parent / "SHA256"
            digest = sidecar.read_text(encoding="ascii").split()[0]
        check_hash(override, digest)
        dump = override
    if dump.suffix == ".dump":
        with dump.open("rb") as f:
            require(f.read(5) == b"PGDMP", "Invalid custom dump header")
    return dump, archive


def unpack(archive, target, *, allow_pending=False):
    """Only materialize regular media and importer state. Never extract session credentials."""
    left = shutil.disk_usage(target).free - 5 * 1024**3
    with tarfile.open(archive, "r|gz") as tar:
        for item in tar:
            require("\\" not in item.name and not item.name.startswith("/")
                    and ".." not in item.name.split("/"), "Unsafe archive path")
            if item.isdir():
                continue
            require(item.isfile(), "Archive contains a link or special file")
            path = Path(item.name)
            if path.parent == Path("telegram-importer/sessions") or path.name == ".gitkeep":
                continue
            if path.parent == MEDIA:
                if not (allow_pending and re.fullmatch(r"\.manual-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.pending", path.name)):
                    media_name(path.name)
            else:
                require(path in (STATE, STATE.with_name(STATE.name + "-wal")), "Unexpected archive member")
            left -= item.size
            require(left >= 0 and item.size >= 0, "Insufficient restore space")
            dest = target / path
            dest.parent.mkdir(parents=True, exist_ok=True)
            with tar.extractfile(item) as source, dest.open("xb") as file:
                shutil.copyfileobj(source, file)
    require((target / STATE).is_file(), "Missing SQLite journal")


@contextmanager
def temporary_postgres(*, password=None):
    # No ports, host files or access to the project network. No production credentials.
    name = "melltok-restore-" + secrets.token_hex(8)
    docker("run", "--pull=never", "--rm", "-d", "--network", "none", "--name", name,
           "-e", "POSTGRES_DB=melltok", "-e", "POSTGRES_PASSWORD", "postgres:16.16-alpine",
           env={**os.environ, "POSTGRES_PASSWORD": password or secrets.token_hex(32)}, stdout=subprocess.DEVNULL)
    try:
        for _ in range(90):
            probe = subprocess.run(["docker", "exec", name, "pg_isready", "-h", "127.0.0.1",
                                    "-U", "postgres", "-d", "melltok"], stdout=subprocess.DEVNULL,
                                   creationflags=CHILD_FLAGS)
            if probe.returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Temporary PostgreSQL did not become ready")
        yield name
    finally:
        docker("rm", "-f", "-v", name, stdout=subprocess.DEVNULL)


def import_database(dump, container, db="melltok"):
    args = ("exec", "-i", container)
    if dump.suffix == ".dump":
        with dump.open("rb") as stream:
            docker(*args, "pg_restore", "--single-transaction", "--no-owner", "--no-privileges",
                   "-U", "postgres", "-d", db, stdin=stream, stderr=subprocess.PIPE)
    else:
        text = dump.read_text(encoding="utf-8-sig")
        # Legacy dumps refer to the original database role, absent on a clean server.
        text = re.sub(r"(?m)^ALTER [^\n]+ OWNER TO [^;\n]+;\s*$", "", text)
        docker(*args, "psql", "-Xq", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", db,
               input=text.encode(), stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    if query("SELECT to_regclass('public.user_sessions') IS NOT NULL", container, db) == "t":
        query("TRUNCATE public.user_sessions", container, db)


def test_account(container):
    """Second round trip, in isolated databases only. Do not contaminate the recovered copy."""
    account = "restore_" + secrets.token_hex(8)
    ordered = int(query(SCHEMA, container)) >= 17
    ordering = """
        UPDATE collection_items SET resume_point=true, sort_position=11
        WHERE collection_id IN (SELECT c.id FROM video_collections c JOIN users u ON u.id=c.user_id
                                WHERE u.username='{account}');
        INSERT INTO collection_items(collection_id,video_id,sort_position)
        SELECT c.id,(SELECT max(id) FROM videos WHERE status='ACTIVE'),22
        FROM video_collections c JOIN users u ON u.id=c.user_id
        WHERE u.username='{account}' AND (SELECT count(*) FROM videos WHERE status='ACTIVE') > 1;
    """.format(account=account) if ordered else ""
    query(f"""
        BEGIN;
        INSERT INTO users(username,password_hash,role) VALUES ('{account}', 'disabled', 'USER');
        INSERT INTO video_collections(user_id,name,name_key)
            SELECT id,'Check','check' FROM users WHERE username='{account}';
        INSERT INTO collection_items(collection_id,video_id)
            SELECT c.id,(SELECT min(id) FROM videos WHERE status='ACTIVE') FROM video_collections c
            JOIN users u ON u.id=c.user_id WHERE u.username='{account}';
        {ordering}
        INSERT INTO video_progress(user_id,video_id,position_sec,max_position_sec)
            SELECT id,(SELECT min(id) FROM videos WHERE status='ACTIVE'),7,10 FROM users WHERE username='{account}';
        INSERT INTO user_preferences(user_id,type,value,score,selected)
            SELECT id,'CATEGORY','спорт',4,true FROM users WHERE username='{account}';
        COMMIT;
    """, container)
    fixture = docker("exec", container, "pg_dump", "-Fc", "-U", "postgres", "-d", "melltok",
                     stdout=subprocess.PIPE).stdout
    query("CREATE DATABASE roundtrip", container)
    docker("exec", "-i", container, "pg_restore", "--single-transaction", "-U", "postgres",
           "-d", "roundtrip", input=fixture, stderr=subprocess.PIPE)
    count = query(f"""
        SELECT count(*) FROM users u JOIN video_collections c ON c.user_id=u.id
        JOIN collection_items i ON i.collection_id=c.id
        JOIN video_progress p ON p.video_id=i.video_id AND p.user_id=u.id
        JOIN user_preferences f ON f.user_id=u.id
        WHERE u.username='{account}' AND c.name='Check' AND p.position_sec=7 AND p.max_position_sec=10
          AND f.type='CATEGORY' AND f.value='спорт' AND f.score=4 AND f.selected
    """, container, "roundtrip")
    require(count == "1", "Test account round trip failed")
    if ordered:
        positions = query(f"""
            SELECT string_agg(i.sort_position::text || '/' || i.resume_point::int, ',' ORDER BY i.sort_position DESC)
            FROM users u JOIN video_collections c ON c.user_id=u.id JOIN collection_items i ON i.collection_id=c.id
            WHERE u.username='{account}'
        """, container, "roundtrip")
        expected = "22/0,11/1" if int(query("SELECT count(*) FROM videos WHERE status='ACTIVE'", container)) > 1 else "11/1"
        require(positions == expected, "Order or resume marker lost")
        print("Collection order and resume marker verified.", flush=True)
    print("Round trip passed: collection item, playback 7/10, selected interest and score.", flush=True)


def rebuild(root):
    target = root / "storage/search-index"
    target.mkdir()
    docker("run", "--rm", "--pull=never", "--network", "none", "--cpus=4", "--memory=3g",
           "-v", f"{root / MEDIA}:/videos:ro", "-v", f"{ROOT / 'storage/search-models'}:/models:ro",
           "-v", f"{target}:/index", "melltok-video-search", "python", "-B", "-c", """
import sqlite3
from encoder import Encoder
from indexer import Index
idx = Index(Encoder())
with sqlite3.connect(idx.db) as db:
    idx.sync(db)
    count = db.execute('select count(*) from clips').fetchone()[0]
    print('Rebuilt CLIP:', count, '/', idx.total, 'errors:', idx.errors, flush=True)
    if count != idx.total or idx.errors or db.execute('pragma integrity_check').fetchone()[0] != 'ok':
        raise SystemExit('Incomplete search index')
""")


@audited("restore-or-verify")
def restore(folder, destination=None, override=None, digest=None, verify_only=False,
            test_user=False, reindex=False):
    start = time.monotonic()
    dump, archive = verify(folder, override, digest)
    print("All input checksums verified.", flush=True)
    if verify_only:
        return
    if destination:
        require(not destination.exists(), "Use a new recovery directory")
    parent = destination.parent if destination else BACKUPS
    parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=parent, prefix=".restore-") as tmp:
        staging = Path(tmp)
        private(staging)
        unpack(archive, staging)
        with temporary_postgres() as container:
            import_database(dump, container)
            version = query(SCHEMA, container)
            videos = catalog(container)
            files = check_media(staging, videos)
            deletions = deletion_receipts(lambda sql: query(sql,container),version)
            ready = check_state(staging / STATE, videos, staging / MEDIA, legacy=dump.suffix == ".sql", deletions=deletions)
            print(f"Restored V{version}: {len(videos)} video hashes, {len(files)-len(videos)} images, "
                  f"{ready} import jobs in {time.monotonic()-start:.1f}s", flush=True)
            if destination:
                with (staging / DUMP).open("xb") as f:
                    docker("exec", container, "pg_dump", "-Fc", "--no-acl", "-U", "postgres",
                           "-d", "melltok", stdout=f)
            if test_user:
                test_account(container)
        if reindex:
            rebuild(staging)
        if destination:
            staging.rename(destination)
            print("Recovered files and clean database.dump:", destination)
    print(f"Restore verified in {time.monotonic()-start:.1f}s. Live project unchanged.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    save = commands.add_parser("backup")
    save.add_argument("--retention", type=int, default=0)
    recover = commands.add_parser("restore")
    recover.add_argument("folder", type=Path)
    recover.add_argument("--dump", type=Path)
    recover.add_argument("--sha256")
    recover.add_argument("--verify-only", action="store_true")
    recover.add_argument("--test-account", action="store_true")
    recover.add_argument("--rebuild-index", action="store_true")
    for command in (save, recover):
        command.add_argument("--destination", type=Path)
    args = parser.parse_args()
    try:
        output = args.destination.absolute() if args.destination else None
        if args.action == "backup":
            require(0 <= args.retention <= 3650 and not (args.retention and output), "Invalid retention options")
            backup(output, args.retention)
        else:
            restore(args.folder, output, args.dump, args.sha256, args.verify_only, args.test_account, args.rebuild_index)
    except (OSError, sqlite3.Error, ValueError, KeyError, tarfile.TarError, subprocess.SubprocessError) as exc:
        raise SystemExit(f"Stopped: {exc}") from exc
