"""Synthetic worker device, isolated registry and local stand-in for Ollama."""
import hashlib
import json
from pathlib import Path
import secrets
import shutil

ROOT = Path(__file__).resolve().parents[1]


def mount(src, dst, write=False):
    return ["--mount", f"type=bind,src={src},dst={dst}" + ("" if write else ",readonly")]


def prepare(root):
    for folder in ("ai-worker", "telegram-importer", "docs", "media", "access", "client"):
        (root / folder).mkdir()
    sources = [ROOT / "ai-worker" / name for name in
               ("worker.py", "local_model.py", "transport.py", "runtime_limits.py")]
    sources.extend([ROOT / "telegram-importer/topic_inference.py", ROOT / "docs/worker_contract.py"])
    for source in sources:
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
