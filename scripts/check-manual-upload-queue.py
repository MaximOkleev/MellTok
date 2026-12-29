"""Isolated manual-upload queue checks using only synthetic clips and fresh Docker volumes."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import json
import secrets
import struct
import tempfile
import time
import uuid
import requests

from budget_lab import Lab, ROOT, MEDIA, IMPORTER, docker


def main():
    if not __debug__:
        raise RuntimeError("Run with assertions enabled")
    out = ROOT / "build" / ("queue-" + secrets.token_hex(5))
    out.mkdir()
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as root:
        lab = Lab(Path(root), ROOT / "build/av39", out, reserve_host=True)
        lab.env.update(CLOUD_BACKEND_IMAGE="mtq-backend:verified", CLOUD_WEB_IMAGE="mtq-web:verified")
        results = {}
        paused = False
        try:
            lab.start()
            clip = docker("run", "--rm", "--network", "none", "--pull", "never", IMPORTER,
                          "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=160x240:duration=2",
                          "-c:v", "libx264", "-threads", "1", "-movflags", "frag_keyframe+empty_moov",
                          "-f", "mp4", "pipe:1")
            def variant(n):
                return clip + struct.pack(">I4sI", 12, b"free", n)
            endpoint = lab.origin + "/api/admin/videos/upload-queue"
            admin = requests.Session()
            admin.trust_env = False
            admin.headers.update({"X-MellTok-Request": "1"})
            def login():
                r = admin.post(lab.origin + "/api/auth/login",
                               json={"username": "budget-admin", "password": lab.password}, timeout=30)
                assert r.ok, r.status_code
            login()
            assert admin.get(endpoint, timeout=20).json()["enabled"]
            assert requests.get(endpoint, timeout=20).status_code in (401, 403)
            def submit(n, key=None, data=None):
                with requests.Session() as s:
                    s.trust_env = False
                    s.headers.update(admin.headers)
                    s.cookies.update(admin.cookies)
                    return s.post(endpoint, data={"requestId": key or str(uuid.uuid4())},
                                  files={"file": (f"synthetic-{n}.mp4", variant(n) if data is None else data,
                                                  "video/mp4")}, timeout=60)
            def rows():
                r = admin.get(endpoint, timeout=20)
                assert r.ok, (r.status_code, r.text[:200])
                return {item["id"]: item for item in r.json()["items"]}
            def wait_for(ids, expected="QUARANTINED", timeout=250):
                start = time.monotonic()
                while time.monotonic() - start < timeout:
                    current = rows()
                    statuses = [current.get(i, {}).get("status") for i in ids]
                    if statuses == [expected] * len(ids):
                        return round(time.monotonic() - start, 2)
                    if expected != "FAILED" and "FAILED" in statuses:
                        raise AssertionError([current.get(i) for i in ids])
                    time.sleep(2)
                raise AssertionError("Timed out: " + str(statuses))
            for count, first in [(1, 10), (3, 20), (5, 30)]:
                start = time.monotonic()
                with ThreadPoolExecutor(max_workers=count) as pool:
                    responses = list(pool.map(submit, range(first, first + count)))
                assert all(r.status_code == 202 for r in responses), [(r.status_code, r.text[:200]) for r in responses]
                ids = [r.json()["id"] for r in responses]
                assert len(set(ids)) == count
                admitted = round(time.monotonic() - start, 2)
                completed = wait_for(ids)
                results[str(count)] = {"accepted": count, "admitSeconds": admitted, "scanSeconds": completed}
                print(count, "accepted and quarantined", results[str(count)], flush=True)
            key = str(uuid.uuid4())
            a = submit(100, key)
            b = submit(100, key)
            assert a.status_code == b.status_code == 202 and a.json()["id"] == b.json()["id"]
            c = submit(101, key)
            assert c.status_code == 409, (c.status_code, c.text[:200])
            d = submit(100)
            assert d.status_code == 409, (d.status_code, d.text[:200])
            wait_for([a.json()["id"]])
            results["idempotency"] = True
            broken = submit(1010, data=clip[:24])
            assert broken.status_code == 202, (broken.status_code, broken.text[:300])
            wait_for([broken.json()["id"]], "FAILED")
            assert rows()[broken.json()["id"]]["videoId"] is None
            results["invalidMediaRejected"] = True
            marker = "/videos/.queue-quota-" + secrets.token_hex(8)
            docker("exec", lab.ids["backend"], "truncate", "-s", str(MEDIA), marker)
            try:
                full = submit(200)
                assert full.status_code == 507 and full.json()["code"] == "STORAGE_QUOTA", (full.status_code, full.text[:200])
            finally:
                docker("exec", lab.ids["backend"], "truncate", "-s", "0", marker)
            recovered = submit(200)
            assert recovered.status_code == 202
            wait_for([recovered.json()["id"]])
            results["quota"] = True
            print("idempotency, invalid payload, quota passed", flush=True)
            lab.finish()
            # Hold the scanner in the disposable container so the queue can be observed before restart.
            docker("pause", lab.ids["upload-check"])
            paused = True
            queued = [submit(300 + i) for i in range(3)]
            assert all(r.status_code == 202 for r in queued)
            ids = [r.json()["id"] for r in queued]
            time.sleep(4)
            assert all(rows()[i]["status"] in ("SCANNING", "QUEUED") for i in ids)
            lab.compose("restart", "backend")
            docker("unpause", lab.ids["upload-check"])
            paused = False
            deadline = time.monotonic() + 150
            while time.monotonic() < deadline:
                try:
                    r = admin.get(endpoint, timeout=3)
                    if r.ok:
                        break
                except requests.RequestException:
                    pass
                time.sleep(2)
            else:
                raise RuntimeError("Backend did not recover")
            wait_for(ids)
            results["restart"] = True
            assert lab.sql(b"select count(*) from videos where status='ACTIVE'") == b"0"
            assert lab.sql(b"select count(*) from manual_uploads where status in ('QUEUED','SCANNING')") == b"0"
            results["noAutomaticPublication"] = True
            print("restart and publication guard passed", flush=True)
            lab.save("result", results)
            print(json.dumps(results), flush=True)
        finally:
            if paused:
                docker("unpause", lab.ids["upload-check"])
            lab.close()


if __name__ == "__main__":
    main()
