"""End-to-end disposable test. No published ports, external networks or production volumes."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]


def docker(*args, env=None):
    return subprocess.check_output(["docker", *args], env=env, text=True, encoding="utf-8", timeout=180).strip()


def mount(src, dst, write=False):
    return ["--mount", f"type=bind,src={src},dst={dst}" + ("" if write else ",readonly")]


def verify(root, backend, importer):
    for folder in ("ai-worker", "telegram-importer", "docs", "media", "access", "client"):
        (root / folder).mkdir()
    for source in [*sorted((ROOT / "ai-worker").glob("*.py")), ROOT / "telegram-importer/topic_inference.py",
                   ROOT / "docs/worker_contract.py"]:
        shutil.copyfile(source, root / source.relative_to(ROOT))
    (root / "client/MellTok/worker").mkdir(parents=True)
    key = "test." + secrets.token_hex(32)
    (root / "access/workers").write_text("test " + hashlib.sha256(key.encode()).hexdigest(), encoding="ascii")
    (root / "client/device.key").write_text(key, encoding="ascii")
    (root / "client/config.json").write_text(json.dumps({
        "workerId": "test", "tokenFile": "/private/device.key", "server": "http://127.0.0.1:8080",
        "ffmpeg": "/usr/bin/ffmpeg"
    }), encoding="utf-8")
    (root / "client/model.py").write_text("""
import http.server, json, time, pathlib
class Model(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args): pass
    def reply(self, body):
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())
    def do_GET(self):
        self.reply({"models":[{"name":"moondream:latest"}]})
    def do_POST(self):
        data=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        assert data["images"][0].startswith("/9j/")
        with open("/private/calls","a") as out: out.write("x")
        time.sleep(7 if pathlib.Path("/private/slow").exists() else 0)
        self.reply({"response":json.dumps("B")})
http.server.ThreadingHTTPServer(("127.0.0.1",11434),Model).serve_forever()
""", encoding="utf-8")
    (root / "client/slow").touch()
    run = ["run", "--rm", "--pull", "never"]
    for i in range(1, 4):
        docker(*run, "--network", "none", *mount(root / "media", "/media", True), "--entrypoint",
               "ffmpeg", importer, "-v", "error", "-f", "lavfi", "-i", f"testsrc2=size=160x240:rate={i+5}",
               "-t", "3", "-c:v", "libx264", "-threads", "1", f"/media/{i}.mp4")
    env = dict(os.environ, ADMIN_PASSWORD=secrets.token_hex(24), POSTGRES_PASSWORD=secrets.token_hex(32), JWT_SECRET=secrets.token_hex(32),
               IMPORT_TOKEN=secrets.token_hex(32))
    env["SPRING_DATASOURCE_PASSWORD"] = env["POSTGRES_PASSWORD"]
    containers = []

    def start(*args):
        cid = docker(*run, "-d", *args, env=env)
        containers.append(cid)
        return cid

    def stop(cid):
        docker("stop", "-t", "2", cid)
        containers.remove(cid)

    def wait(condition):
        for _ in range(90):
            if condition():
                return
            time.sleep(1)
        raise TimeoutError("Isolated worker check timed out")

    try:
        db = start("--network", "none", "--tmpfs", "/var/lib/postgresql/data",
                   "-e", "POSTGRES_PASSWORD", "postgres:16-alpine")
        net = ["--network", "container:" + db]
        wait(lambda: "accepting connections" in docker("exec", db, "sh", "-c",
                                                      "pg_isready -h 127.0.0.1 -U postgres || true"))
        start(*net, *mount(root / "access", "/access"), *mount(root / "media", "/videos", True),
              "-e", "SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/postgres",
              "-e", "SPRING_DATASOURCE_USERNAME=postgres", "-e", "SPRING_DATASOURCE_PASSWORD",
              "-e", "JWT_SECRET", "-e", "IMPORT_TOKEN", "-e", "ADMIN_USERNAME=queue-admin", "-e", "ADMIN_PASSWORD",
              "-e", "APP_COOKIE_SECURE=false", "-e", "AI_WORKER_REGISTRY=/access/workers",
              "-e", "AI_LOCAL_WORKER_ENABLED=false", "-e", "AI_REMOTE_LEASE_SECONDS=5",
              "-e", "AI_JOB_REAP_DELAY_MS=1000", "-e", "AI_JOB_REAP_INITIAL_DELAY_MS=1000",
              backend)
        box = start(*net, *mount(root / "client", "/private", True),
                    *sum([mount(root / d, "/project/" + d) for d in ("ai-worker", "telegram-importer", "docs")], []),
                    "-e", "LOCALAPPDATA=/private", "--entrypoint", "python", importer, "/private/model.py")
        wait(lambda: "UP" in docker("exec", db, "sh", "-c",
                                    "wget -qO- http://127.0.0.1:8080/actuator/health 2>/dev/null || true"))

        def sql(query):
            return docker("exec", db, "psql", "-U", "postgres", "-Atc", query)

        cli = ["python", "-I", "-B", "/project/ai-worker/worker.py"]

        def worker(command):
            return docker("exec", box, *cli, command, "--config", "/private/config.json")

        for i in range(1, 4):
            path = root / f"media/{i}.mp4"
            checksum = hashlib.sha256(path.read_bytes()).hexdigest()
            sql(f"insert into videos(id,stored_file_name,size_bytes,file_hash) values "
                f"({i},'{i}.mp4',{path.stat().st_size},'{checksum}')")

        def panel(checks):
            # Separate client. The worker never receives admin credentials.
            docker(*run, *net, "-e", "ADMIN_PASSWORD", "--entrypoint", "python", importer, "-c", """
import os, requests
client = requests.Session()
client.trust_env = False
client.headers["X-MellTok-Request"] = "1"
def api(method, path, **kwargs):
    r = client.request(method, "http://127.0.0.1:8080/api/" + path, timeout=10, **kwargs)
    r.raise_for_status()
    return r.json() if r.content else None
api("POST", "auth/login", json=dict(username="queue-admin", password=os.environ["ADMIN_PASSWORD"]))
def state(): return api("GET", "admin/ai/queue")
def enqueue(): return api("POST", "admin/videos/ai-analyze/unprocessed")
def pause(value): api("PUT", "admin/ai/queue", params={"paused":value})
""" + checks, env=env)

        panel("""
assert state()["unprocessed"] == 3 and not state()["online"]
assert len(enqueue()) == 1 and not enqueue()
assert state()["waiting"] == 3 and state()["batchTotal"] == 3
pause("true")
assert state()["paused"]
""")
        worker("run")
        panel("""
assert state()["waiting"] == 3 and state()["workerVersion"] == "1.3.0"
assert state()["modelAvailable"] is True
pause("false")
""")
        worker("check")
        assert sql("select sum(attempts) from video_ai_jobs") == "0"
        calls = root / "client/calls"
        command = "echo $$ >/private/pid; exec " + " ".join(cli) + " run --config /private/config.json"
        docker("exec", "-d", box, "sh", "-c", command)
        wait(calls.exists)
        docker("exec", box, "sh", "-c", "kill -9 $(cat /private/pid)")
        wait(lambda: sql("select count(*) from video_ai_jobs where status='QUEUED'") == "1")
        docker("exec", "-d", box, "sh", "-c", command)
        wait(lambda: calls.stat().st_size == 2)
        worker("stop")
        wait(lambda: sql("select count(*) from videos where ai_status='READY'") == "1")
        panel("assert state()['waiting'] == 2 and state()['batchDone'] == 1")
        (root / "client/slow").unlink()
        worker("run")
        worker("run")
        assert sql("select count(*) from videos where ai_status='READY' and category_source='AI'") == "3"
        panel("assert state()['ready'] == state()['batchDone'] == 3 and not enqueue()")
        assert sql("select sum(attempts) from video_ai_jobs") == "4"
        assert calls.stat().st_size == 4 and not list(root.rglob("*.part"))
        print("PASS: check, forced exit, reaper, heartbeat, stop, drain, empty queue, cleanup")
    finally:
        for cid in reversed(containers[:]):
            try:
                stop(cid)
            except subprocess.CalledProcessError:
                print("Check disposable container", cid[:12])


if __name__ == "__main__":
    (ROOT / "build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as directory:
        parser = argparse.ArgumentParser(description=__doc__)
        parser.add_argument("--backend-image", default="melltok-backend:verify")
        parser.add_argument("--importer-image", default="melltok-telegram-importer:verify")
        args = parser.parse_args()
        verify(Path(directory), args.backend_image, args.importer_image)
