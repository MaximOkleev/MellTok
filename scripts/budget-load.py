"""Stage 39. Runs against a new disposable local project only. Never accepts a target URL."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
from pathlib import Path
import secrets
import subprocess
import tempfile
import threading
import time
import uuid

import requests
from budget_lab import Lab, ROOT, docker, IMPORTER, MEDIA


class ScannerBusy(Exception):
    """The API explicitly declined a concurrent scan."""


class Traffic:
    def __init__(self, lab, writer, queued_uploads=False):
        self.lab = lab
        self.writer = writer
        self.lock = threading.Lock()
        self.phase = "setup"
        self.queued_uploads = queued_uploads
        self.users = [dict(username=f"viewer{i}", password=secrets.token_hex(14)) for i in range(5)]
        self.admin = self.session()

    @staticmethod
    def session():
        client = requests.Session()
        client.trust_env = False
        client.headers.update({"X-MellTok-Request": "1", "Accept-Encoding": "identity"})
        return client

    def request(self, client, label, path, method="GET", **kwargs):
        start = time.monotonic()
        status = size = 0
        try:
            r = client.request(method, self.lab.origin + path, timeout=(5, 360), allow_redirects=False, **kwargs)
            status, size = r.status_code, len(r.content)
            if label == "upload" and status == 400 and r.json().get("code") == "SCAN_BUSY":
                label = "scan_busy"
                raise ScannerBusy
            if not 200 <= status < 300:
                raise RuntimeError(f"{label} HTTP {status}")
            return r
        finally:
            ms = round((time.monotonic() - start) * 1000, 2)
            with self.lock:
                self.writer.writerow([round(time.time(), 3), self.phase, label, status, ms, size])

    def setup(self):
        for account in self.users:
            with self.session() as client:
                self.request(client, "register", "/api/auth/register", "POST", json=account)
                self.request(client, "logout", "/api/auth/logout", "POST")
        self.request(self.admin, "login", "/api/auth/login", "POST",
                     json=dict(username="budget-admin", password=self.lab.password))
        self.clip = docker("run", "--rm", "--network", "none", "--pull", "never", IMPORTER,
                           "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=480x854:rate=25:duration=12",
                           "-an", "-c:v", "libx264", "-threads", "1", "-preset", "ultrafast", "-b:v", "2100k",
                           "-movflags", "frag_keyframe+empty_moov", "-f", "mp4", "pipe:1")

    def viewer(self, i, duration):
        with self.session() as client:
            def call(*args, **kwargs):
                return self.request(client, *args, **kwargs)
            call("login", "/api/auth/login", "POST", json=self.users[i])
            call("manifest", "/manifest.webmanifest").json()
            assert b"addEventListener" in call("sw", "/sw.js").content
            cid = call("collection", "/api/me/collections", "POST",
                       json={"name": "Clips " + secrets.token_hex(3), "videoId": i + 1}).json()
            assert cid and call("library", "/api/me/collections").json()
            start = time.monotonic()
            n = 0
            while time.monotonic() - start < duration:
                vid = (i * 43 + n) % 250 + 1
                if n % 6 == 0:
                    assert call("feed", "/api/videos/recommended/page", "POST").json()["items"]
                    found = call("search", "/api/videos/search?q=synthetic").json()
                    assert found["items"] and found["searchCoverage"] == "METADATA"
                path = f"/api/videos/{vid}"
                for offset in (0, 1048576):
                    end = offset + 524287
                    media = call("range", path + "/file", headers={"Range": f"bytes={offset}-{end}"})
                    assert media.status_code == 206 and len(media.content) == 524288
                    assert media.headers["Content-Range"].startswith(f"bytes {offset}-{end}/")
                call("progress", path + "/progress", "POST",
                     json=dict(positionSec=4, durationSec=12, watchedSec=4))
                n += 1
                time.sleep(max(0, start + n * 4 - time.monotonic()))
            call("logout", "/api/auth/logout", "POST")

    def upload(self, number):
        with self.session() as client:
            client.cookies.update(self.admin.cookies)
            self.publish(client, number)

    def publish(self, client, number):
        data = self.clip + b"\x00\x00\x00\x0cfree" + number.to_bytes(4, "big")
        if self.queued_uploads:
            path = "/api/admin/videos/upload-queue"
            ticket = self.request(client, "upload_admit", path, "POST",
                                  files={"file": (f"synthetic-{number}.mp4", data, "video/mp4")},
                                  data={"caption": f"Stage 39 test {number}", "requestId": str(uuid.uuid4())})
            assert ticket.status_code == 202
            ticket_id = ticket.json()["id"]
            deadline = time.monotonic() + 300
            while time.monotonic() < deadline:
                rows = self.request(client, "upload_poll", path).json()
                assert rows["enabled"]
                current = next((item for item in rows["items"] if item["id"] == ticket_id), None)
                if current and current["status"] == "QUARANTINED":
                    vid = current["videoId"]
                    assert vid is not None
                    break
                assert current and current["status"] in ("QUEUED", "SCANNING"), current
                time.sleep(2)
            else:
                raise RuntimeError("Queued upload did not reach quarantine")
        else:
            video = self.request(client, "upload", "/api/admin/videos/upload", "POST",
                                 files={"file": (f"synthetic-{number}.mp4", data, "video/mp4")},
                                 data={"caption": f"Stage 39 test {number}"}).json()
            assert video["status"] == "QUARANTINED" and video["publicationRights"] == "UNKNOWN"
            vid = video["id"]
        approved = self.request(client, "approve", f"/api/admin/videos/{vid}/upload-approval", "POST",
                                json=dict(reviewed=True, acceptWarnings=True, publicationAuthorized=True)).json()
        assert approved["status"] == "ACTIVE"

    def round(self, count, duration, number, uploads, recover=False):
        self.phase = ("online" if recover else "offline") + f"-{number}-{count}"
        print(time.time(), self.phase, flush=True)
        with ThreadPoolExecutor(max_workers=count + uploads + 1) as pool:
            tasks = [pool.submit(self.viewer, i, duration) for i in range(count)]
            if recover:
                tasks.append(pool.submit(self.lab.worker))
            pending = {pool.submit(self.upload, number + 1000*i): number + 1000*i
                       for i in range(uploads)}
            for _ in range(3):
                assert self.request(self.admin, "admin", "/api/admin/system").json()["database"]["status"] == "UP"
                time.sleep(2)
            retry = []
            for task, clip in pending.items():
                try:
                    task.result()
                except ScannerBusy:
                    retry.append(clip)
            if retry:
                if self.queued_uploads or uploads != 2 or len(retry) != 1:
                    raise RuntimeError("Unexpected scanner contention")
                print(self.phase, "SCAN_BUSY, retry once after the other upload", flush=True)
                self.upload(retry[0])
            for task in tasks:
                task.result()
        self.lab.save("disk-" + self.phase, self.lab.snapshot())

    def quota_test(self):
        # Create a sparse file only in the verified disposable media volume. No disk filling.
        cid = self.lab.ids["backend"]
        marker = "/videos/.budget39-" + secrets.token_hex(8)
        before = self.lab.snapshot()["/videos"]
        docker("exec", cid, "truncate", "-s", str(MEDIA), marker)
        try:
            allocated = self.lab.snapshot()["/videos"] - before
            assert allocated < 1024**2
            response = self.admin.post(self.lab.origin + "/api/admin/videos/upload", timeout=60,
                                       files={"file": ("quota.mp4", self.clip, "video/mp4")})
            assert response.status_code == 507 and response.json()["code"] == "STORAGE_QUOTA"
            read = self.admin.get(self.lab.origin + "/api/videos/1/file",
                                  headers={"Range": "bytes=0-63"}, timeout=20)
            assert read.status_code == 206 and len(read.content) == 64
        finally:
            docker("exec", cid, "truncate", "-s", "0", marker)
        # Reuse the same bytes after releasing the reservation.
        response = self.admin.post(self.lab.origin + "/api/admin/videos/upload", timeout=360,
                                   files={"file": ("quota.mp4", self.clip, "video/mp4")})
        assert response.status_code == 200 and response.json()["status"] == "QUARANTINED"
        self.lab.save("quota", dict(sparseBytes=MEDIA, allocatedDelta=allocated, rejected=507,
                                    code="STORAGE_QUOTA", existingRange=206, retry=200))

    def run(self, args):
        self.setup()
        job = self.request(self.admin, "enqueue", "/api/admin/videos/ai-analyze", "POST",
                           json={"ids": [1, 2, 3]}).json()
        assert job["status"] == "QUEUED"
        start = time.monotonic()
        path = "/api/admin/videos/ai-jobs/" + str(job["id"])

        def probe():
            state = self.request(self.admin, "job", path).json()
            assert state["status"] == "QUEUED" and state["attempts"] == 0
            assert self.request(self.admin, "heartbeat", "/api/videos/latest").json()
            print(time.time(), "offline seconds", int(time.monotonic() - start), "queued", flush=True)

        for number, count in enumerate([1, 3, 5] * args.repeat, 1):
            self.round(count, args.seconds, number, args.uploads)
            probe()
        self.phase = "offline-probe"
        while time.monotonic() - start < args.offline:
            time.sleep(min(60, max(0, args.offline - (time.monotonic() - start))))
            probe()
        elapsed = time.monotonic() - start
        self.lab.save("outage", dict(seconds=elapsed, attempts=0, status="QUEUED"))
        self.round(5, args.seconds, number + 1, args.uploads, recover=True)
        state = self.request(self.admin, "job", path).json()
        ready = int(self.lab.sql(b"select count(*) from videos where id in (1,2,3) and ai_status='READY'"))
        self.lab.save("recovered", dict(status=state["status"], attempts=state["attempts"], ready=ready))
        assert ready == 3 and state["status"] == "READY"
        if args.quota_check:
            self.quota_test()
        self.phase = "teardown"
        self.request(self.admin, "logout", "/api/auth/logout", "POST")
        self.admin.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--av-database", type=Path, required=True)
    parser.add_argument("--seconds", type=int, default=64)
    parser.add_argument("--offline", type=int, default=3600)
    parser.add_argument("--repeat", type=int, default=2)
    parser.add_argument("--uploads", type=int, default=1, choices=range(1, 6))
    parser.add_argument("--queued-uploads", action="store_true", help="Use the durable manual upload queue instead of the legacy endpoint")
    parser.add_argument("--reserve-host", action="store_true", help="Leave 512 MiB outside container caps")
    parser.add_argument("--quota-check", action="store_true")
    parser.add_argument("--browser-check", action="store_true")
    args = parser.parse_args()
    if not __debug__ or min(args.seconds, args.repeat) < 1 or not args.av_database.is_dir():
        parser.error("Use positive durations, a signature directory and enabled assertions")
    if args.uploads > 2 and not args.queued_uploads:
        parser.error("Three to five concurrent uploads require --queued-uploads")
    out = ROOT / "build" / ("budget-" + secrets.token_hex(5))
    out.mkdir(parents=True)
    print(out, flush=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as tmp:
        lab = Lab(Path(tmp), args.av_database, out, args.reserve_host)
        try:
            lab.start()
            lab.seed()
            lab.save("disk-initial", lab.snapshot())
            if args.browser_check:
                with (out / "browser.jsonl").open("wb") as browser:
                    subprocess.run(["node", str(ROOT / "scripts/check-budget-ui.cjs"), lab.name],
                                   check=True, timeout=180, stdout=browser)
            with (out / "http.csv").open("w", newline="", buffering=1) as log:
                writer = csv.writer(log)
                writer.writerow(["epoch", "phase", "action", "status", "ms", "bytes"])
                Traffic(lab, writer, args.queued_uploads).run(args)
            lab.finish()
        finally:
            lab.close()
    print("PASS", out, flush=True)


if __name__ == "__main__":
    main()
