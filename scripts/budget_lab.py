"""Disposable stage 39 cloud project. Only synthetic media and fresh, project-scoped volumes."""
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time

from worker_fixture import mount, prepare

ROOT = Path(__file__).resolve().parents[1]
GIB = 1024**3
DISK = 50_000_000_000
RESERVE = 5 * GIB
MEDIA = DISK - RESERVE - 12 * GIB
LIMITS = {"backend": (0.90, 1408), "postgres": (0.25, 512), "web": (0.10, 128),
          "upload-check": (0.75, 2048)}
IMPORTER = "mt39-telegram-importer:test"


def docker(*args, **kwargs):
    return subprocess.check_output(["docker", *args], timeout=300, **kwargs)


def assert_clean_project(lab):
    # Check only the freshly generated Compose project; never prune the host.
    import re
    if not re.fullmatch(r"mt39_[0-9a-f]{14}",lab.name):
        raise ValueError("Not a disposable rehearsal project")
    label="label=com.docker.compose.project="+lab.name
    for args in (("ps","-aq"),("volume","ls","-q"),("network","ls","-q")):
        if docker(*args,"--filter",label).strip():
            raise RuntimeError("Disposable project resources remain")


class Lab:
    def __init__(self, base, av, out, reserve_host=False):
        self.base, self.out = base, out
        self.limits = LIMITS.copy()
        if reserve_host:
            self.limits.update(backend=(0.90, 1024), postgres=(0.25, 384))
        prepare(base)
        self.name = "mt39_" + secrets.token_hex(7)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        self.origin = f"http://127.0.0.1:{port}"
        self.password = secrets.token_hex(24)
        self.env = {k: v for k, v in os.environ.items()
                    if k.upper() in ("PATH", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "SYSTEMROOT",
                                     "HOME", "TEMP", "TMP", "WINDIR", "PROGRAMDATA", "PROGRAMFILES")}
        self.env.update(POSTGRES_PASSWORD=secrets.token_hex(32), JWT_SECRET=secrets.token_hex(32),
                        IMPORT_TOKEN=secrets.token_hex(32), ADMIN_USERNAME="budget-admin",
                        ADMIN_PASSWORD=self.password, FRONTEND_ORIGIN=self.origin, APP_BASE_URL=self.origin,
                        CLOUD_WEB_PORT=str(port), MAX_STORAGE_BYTES=str(MEDIA), MIN_FREE_STORAGE_BYTES=str(RESERVE),
                        CLOUD_WEB_IMAGE="mt39-web:test", CLOUD_BACKEND_IMAGE="mt39-backend:test",
                        CLOUD_UPLOAD_CHECK_IMAGE="mt39-scan:test", UPLOAD_AV_DATABASE_DIR=str(av.resolve()))
        override = {}
        for name, (cpu, mem) in self.limits.items():
            # With the host reserve, test the same checked-in overlay intended for deployment.
            # Only the disposable lab's restart policy belongs in this generated override.
            override[name] = dict(restart="no") if reserve_host else dict(
                cpus=cpu, mem_limit=f"{mem}m", memswap_limit=f"{mem}m", restart="no")
        override["backend"].update(environment={"AI_WORKER_REGISTRY": "/access/workers"},
                                   volumes=[dict(type="bind", source=str(base / "access"), target="/access", read_only=True)])
        (base / "limits.json").write_text(json.dumps({"services": override}), encoding="utf-8")
        (base / "empty.env").touch()
        self.command = ["compose", "--env-file", str(base / "empty.env"), "-p", self.name,
                        "-f", str(ROOT / "docker-compose.cloud.yml")]
        if reserve_host:
            self.command += ["-f", str(ROOT / "docker-compose.cloud-budget.yml")]
        self.command += ["-f", str(base / "limits.json")]
        self.monitors = []
        self.ids = {}
        self.box = None

    def compose(self, *args, **kwargs):
        return docker(*self.command, *args, env=self.env, cwd=ROOT, **kwargs)

    def start(self):
        config = json.loads(self.compose("config", "--format", "json"))
        print("Isolated project:", self.name, flush=True)
        assert set(config["services"]) == set(self.limits)
        assert all(v["name"].startswith(self.name + "_") for v in config["volumes"].values())
        for name, service in config["services"].items():
            assert not service.get("ports") or (name == "web" and service["ports"][0]["host_ip"] == "127.0.0.1")
        self.compose("up", "--no-build", "--pull", "never", "-d", "--wait", "--wait-timeout", "210")
        limits = {}
        for name, (cpu, mem) in self.limits.items():
            cid = self.compose("ps", "-q", name).decode().strip()
            self.ids[name] = cid
            actual = docker("exec", cid, "cat", "/sys/fs/cgroup/cpu.max", "/sys/fs/cgroup/memory.max",
                            "/sys/fs/cgroup/memory.swap.max").decode().split()
            quota, period, ram, swap = map(int, actual)
            assert quota / period == cpu and ram == mem * 1024**2 and swap == 0, actual
            image = docker("inspect", "-f", "{{.Image}}", cid).decode().strip()
            limits[name] = dict(cpu=quota / period, memory=ram, swap=swap, image=image,
                                bytes=int(docker("image", "inspect", "-f", "{{.Size}}", image)))
        quota = docker("exec", self.ids["backend"], "printenv", "MAX_STORAGE_BYTES", "MIN_FREE_STORAGE_BYTES")
        assert list(map(int, quota.split())) == [MEDIA, RESERVE]
        assert sum(c["memory"] for c in limits.values()) <= 4 * GIB
        assert sum(c["cpu"] for c in limits.values()) <= 2
        self.save("limits", dict(containers=limits, diskBudget=DISK, mediaQuota=MEDIA, reserve=RESERVE,
                                 physicalDf=docker("exec", self.ids["backend"], "df", "-k", "/videos").decode()))
        for name, cid in self.ids.items():
            with (self.out / (name + ".tsv")).open("wb") as file:
                file.write(b"epoch\tcpu_us\tmem_bytes\tinactive_file\tpeak_bytes\toom_kill\n")
                file.flush()
                self.monitors.append(subprocess.Popen(["docker", "exec", cid, "sh", "-ec", """
cd /sys/fs/cgroup
while true; do
    printf '%s\\t%s\\t%s\\t%s\\t%s\\t%s\\n' "$(date +%s)" "$(awk '$1=="usage_usec"{print $2}' cpu.stat)" \
        "$(cat memory.current)" "$(awk '$1=="inactive_file"{print $2}' memory.stat)" \
        "$(cat memory.peak)" "$(awk '$1=="oom_kill"{print $2}' memory.events)"
    sleep 2
done
"""], stdout=file))

    def save(self, name, obj):
        (self.out / (name + ".json")).write_text(json.dumps(obj, indent=2), encoding="utf-8")

    def snapshot(self):
        data = {}
        for name, path in {"backend": "/videos", "postgres": "/var/lib/postgresql/data",
                           "upload-check": "/verdicts /incoming /var/lib/clamav"}.items():
            rows = docker("exec", self.ids[name], "du", "-sk", *path.split()).decode().splitlines()
            data.update({row.split()[1]: int(row.split()[0]) * 1024 for row in rows})
        assert sum(data.values()) < DISK - RESERVE
        return data

    def seed(self):
        # Encode actual playable clips. Vary the scene rate and a valid MP4 free box per copy.
        volume = self.name + "_media_data"
        assert docker("volume", "inspect", "-f", '{{index .Labels "com.docker.compose.project"}}',
                      volume).decode().strip() == self.name
        sql = docker("run", "--rm", "--network", "none", "--pull", "never", "--cpus", "1",
                     "-v", volume + ":/videos", IMPORTER, "python", "-c", """
from pathlib import Path
import hashlib, subprocess, struct
for j in range(5):
    raw = subprocess.check_output(['ffmpeg','-v','error','-f','lavfi','-i',
        f'testsrc2=size=480x854:rate={20+j}:duration=12','-c:v','libx264','-preset','ultrafast',
        '-threads','1','-b:v','2100k','-movflags','frag_keyframe+empty_moov','-f','mp4','pipe:1'])
    for i in range(j*50+1,j*50+51):
        data = raw + struct.pack('>I4sI',12,b'free',i)
        path=Path(f'/videos/clip{i}.mp4')
        path.write_bytes(data)
        print(f"INSERT INTO videos(stored_file_name,original_file_name,size_bytes,file_hash,duration_sec,caption,category,tags,publication_rights) VALUES ('{path.name}','{path.name}',{len(data)},'{hashlib.sha256(data).hexdigest()}',12,'Synthetic stream {j} clip {i} scene on a test card','Demo','stream, test, clip{i}','AUTHORIZED');")
""")
        self.sql(sql)
        assert self.sql(b"select count(*) from videos;") == b"250"
        (self.out / "openapi.json").write_bytes(docker("exec", self.ids["backend"], "wget", "-qO-",
                                                     "http://127.0.0.1:8080/api-docs"))

    def sql(self, query):
        return docker("exec", "-i", self.ids["postgres"], "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
                      "-U", "melltok", "-d", "melltok", input=query).strip()

    def worker(self):
        if not self.box:
            mounts = [*mount(self.base / "client", "/private", True)]
            for name in ("ai-worker", "docs", "telegram-importer"):
                mounts.extend(mount(self.base / name, "/project/" + name))
            self.box = docker("run", "--rm", "-d", "--pull", "never", "--network",
                              "container:" + self.ids["backend"], *mounts, "-e", "LOCALAPPDATA=/private",
                              IMPORTER, "python", "/private/model.py").decode().strip()
            time.sleep(1)
        docker("exec", self.box, "python", "-I", "-B", "/project/ai-worker/worker.py",
               "run", "--config", "/private/config.json")

    def finish(self):
        states = {}
        for name, cid in self.ids.items():
            states[name] = docker("inspect", "-f", "{{.RestartCount}} {{.State.OOMKilled}} {{.State.Status}}",
                                  cid).decode().strip()
        self.save("states", states)
        assert all(state == "0 false running" for state in states.values())
        assert all(p.poll() is None for p in self.monitors)

    def close(self):
        try:
            if self.box:
                docker("stop", "-t", "1", self.box)
        finally:
            self.compose("down", "-v", "--timeout", "8")
            for proc in self.monitors:
                proc.wait(timeout=20)
