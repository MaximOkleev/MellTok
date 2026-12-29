"""Smoke test of the minimal cloud stack; creates and removes only a unique disposable project."""
import argparse
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import uuid

import requests

ROOT = Path(__file__).resolve().parents[1]

if not __debug__:
    raise SystemExit("Run the disposable cloud smoke with assertions enabled")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backend-image", default="melltok-cloud-backend")
    parser.add_argument("--web-image", default="melltok-cloud-web")
    parser.add_argument("--importer-image", default="melltok-cloud-importer")
    parser.add_argument("--upload-check-image", default="melltok-cloud-upload-check")
    parser.add_argument("--av-database", type=Path, required=True, help="Prepared disposable ClamAV signatures")
    parser.add_argument("--search-only", action="store_true", help="Use a single synthetic upload for search validation; omit upload regressions")
    parser.add_argument("--browser-check", action="store_true", help="Check the search coverage banner in local Chrome")
    parser.add_argument("--import-check", action="store_true", help="Exercise Telegram import with synthetic messages and isolated scanner")
    parser.add_argument("--expired-lease", action="store_true", help="Exercise V24 persisted lease recovery on restart")
    args = parser.parse_args()
    if not args.av_database.is_dir():
        raise SystemExit("Prepare a ClamAV signatures directory first")
    project = "melltok_cloud_test_" + secrets.token_hex(8)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    origin = f"http://127.0.0.1:{port}"
    username = "smoke-admin"
    password = secrets.token_hex(32)
    env = {k: v for k, v in os.environ.items() if not k.startswith("COMPOSE_")}
    env.update(POSTGRES_DB="melltok", POSTGRES_USER="melltok",
               POSTGRES_PASSWORD=secrets.token_hex(32), JWT_SECRET=secrets.token_hex(32),
               IMPORT_TOKEN=secrets.token_hex(32), ADMIN_USERNAME=username, ADMIN_PASSWORD=password,
               COOKIE_SECURE="false", CLOUD_WEB_PORT=str(port), FRONTEND_ORIGIN=origin, APP_BASE_URL=origin,
               CLOUD_IMPORTER_URL="", CLOUD_SEARCH_VISION_URL="", CLOUD_SEARCH_MODE="metadata", TELEGRAM_API_ID="", TELEGRAM_API_HASH="",
               TELEGRAM_CHAT="", AUTO_IMPORT_ENABLED="false", MIN_FREE_STORAGE_BYTES="0", MAX_STORAGE_BYTES="0",
               CLOUD_BACKEND_IMAGE=args.backend_image, CLOUD_WEB_IMAGE=args.web_image,
               CLOUD_IMPORTER_IMAGE=args.importer_image, CLOUD_UPLOAD_CHECK_IMAGE=args.upload_check_image,
               UPLOAD_AV_DATABASE_DIR=str(args.av_database.resolve()))

    with tempfile.TemporaryDirectory() as tmp:
        dotenv = Path(tmp) / "empty.env"
        dotenv.touch()
        def compose(*cmd, **kwargs):
            return subprocess.run(["docker", "compose", "--env-file", str(dotenv), "-p", project,
                                   "-f", str(ROOT / "docker-compose.cloud.yml"), *cmd],
                                  env=env, cwd=ROOT, check=True, **kwargs)
        config = json.loads(compose("config", "--format", "json", stdout=subprocess.PIPE).stdout)
        assert set(config["services"]) == {"postgres", "upload-check", "backend", "web"}
        assert config["services"]["backend"]["environment"]["SEARCH_VISION_MODE"] == "metadata"
        assert not any(s.get("ports") for key, s in config["services"].items() if key != "web")
        assert all(v.get("name", "").startswith(project + "_") for v in config["volumes"].values())
        try:
            compose("up", "-d", "--wait", "--wait-timeout", "180", "--no-build")
            client = requests.Session()
            client.trust_env = False
            client.headers["X-MellTok-Request"] = "1"
            def api(method, path, **kwargs):
                response = client.request(method, origin + "/api/" + path, timeout=360, **kwargs)
                response.raise_for_status()
                return response
            page = client.get(origin, timeout=15)
            assert page.status_code == 200 and '<div id="root"' in page.text
            api("POST", "auth/login", json=dict(username=username, password=password))
            assert api("GET", "auth/me").json()["role"] == "ADMIN"
            raw = compose("exec", "-T", "upload-check", "ffmpeg", "-v", "error", "-f", "lavfi",
                          "-i", "testsrc2=size=160x240:rate=12:duration=2", "-an",
                          "-c:v", "libx264", "-threads", "1",
                          "-movflags", "frag_keyframe+empty_moov", "-f", "mp4", "pipe:1",
                          stdout=subprocess.PIPE).stdout
            assert raw
            uploaded = api("POST", "admin/videos/upload", files={"file": ("cloud-test.mp4", raw, "video/mp4")},
                           data={"caption": "cloud smoke synthetic"}).json()
            assert uploaded["status"] == "QUARANTINED", uploaded["status"]
            vid = uploaded["id"]
            assert uploaded["uploadReview"] == "PENDING" and uploaded["uploadWidth"] == 160
            assert uploaded["publicationRights"] == "UNKNOWN"
            blocked = client.patch(origin + f"/api/admin/videos/{vid}/status", json={"status": "ACTIVE"}, timeout=30)
            assert blocked.status_code == 409, blocked.status_code
            assert client.get(origin + f"/api/videos/{vid}/file", timeout=30).status_code == 404
            blocked = client.patch(origin + "/api/admin/videos/bulk-meta", json={"ids": [vid], "status": "ACTIVE"}, timeout=30)
            assert blocked.status_code == 409
            if not args.search_only:
                rejected = client.post(origin + "/api/admin/videos/upload", files={"file": ("bad.mp4", raw[:32], "video/mp4")}, timeout=360)
                assert rejected.status_code == 400
                duplicate = client.post(origin + "/api/admin/videos/upload", files={"file": ("duplicate.mp4", raw, "video/mp4")}, timeout=360)
                assert duplicate.status_code == 409
                alternate = compose("exec", "-T", "upload-check", "ffmpeg", "-v", "error", "-f", "lavfi",
                                    "-i", "testsrc2=size=160x240:rate=12:duration=2", "-an",
                                    "-c:v", "libx264", "-threads", "1", "-crf", "35",
                                    "-movflags", "frag_keyframe+empty_moov", "-f", "mp4", "pipe:1",
                                    stdout=subprocess.PIPE).stdout
                similar = api("POST", "admin/videos/upload", files={"file": ("alternate.mp4", alternate, "video/mp4")}).json()
                assert similar["status"] == "QUARANTINED" and similar["similarVideoId"] == vid, similar
            assert client.post(origin + f"/api/admin/videos/{vid}/upload-approval", json={"reviewed": True, "acceptWarnings": True}, timeout=30).status_code == 409
            approved = api("POST", f"admin/videos/{vid}/upload-approval", json={"reviewed": True, "acceptWarnings": True, "publicationAuthorized": True}).json()
            assert approved["status"] == "ACTIVE" and approved["uploadReview"] == "UNCERTAIN"
            for feed in ("videos/latest", "videos/feed"):
                assert vid in [v["id"] for v in api("GET", feed).json()]
            api("PATCH", f"admin/videos/{vid}", json={"category":"Спорт", "tags":"тестметка"})
            for query in ("cloud smoke synthetic", "спорт", "тестметка"):
                found = api("GET", "videos/search", params={"q": query, "strict":"true"}).json()
                assert found["searchCoverage"] == "METADATA"
                assert [v["id"] for v in found["items"]] == [vid], found
            assert vid in [v["id"] for v in api("POST", "videos/recommended/page").json()["items"]]
            if args.browser_check:
                subprocess.run(["node", str(ROOT / "scripts/check-search-ui.cjs"), origin], cwd=ROOT, timeout=60, check=True)
            media = api("GET", f"videos/{vid}/file", headers={"Range": "bytes=0-63"})
            assert media.status_code == 206 and media.content == raw[:64]
            api("POST", f"videos/{vid}/favorite")
            assert vid in [v["id"] for v in api("GET", "videos/favorites").json()]
            assert vid in [v["id"] for v in api("GET", "videos/library/favorites").json()["items"]]
            diagnostics = api("GET", "admin/system").json()
            assert diagnostics["backend"]["status"] == diagnostics["database"]["status"] == "UP"
            assert diagnostics["importer"]["status"] == diagnostics["ollama"]["status"] == "DISABLED"
            job = api("POST", "admin/videos/ai-analyze", json={"ids": [vid]}).json()
            assert job["status"] == "QUEUED"
            time.sleep(5)
            path = "admin/videos/ai-jobs/" + str(job["id"])
            assert api("GET", path).json()["status"] == "QUEUED"
            compose("restart", "backend")
            compose("up", "-d", "--wait", "--wait-timeout", "180", "--no-build")
            pending = api("GET", path).json()
            assert pending["status"] == "QUEUED" and pending["attempts"] == 0
            after_restart = api("GET", "videos/search", params={"q":"тестметка"}).json()
            assert after_restart["searchCoverage"] == "METADATA" and [v["id"] for v in after_restart["items"]] == [vid]
            if args.expired_lease:
                job_id = str(uuid.UUID(str(job["id"])))
                video_id = int(vid)
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input=f"""
                    UPDATE video_ai_jobs SET status='PROCESSING', attempts=1, worker_id='test-offline',
                        lease_until=now()-interval '1 minute' WHERE id='{job_id}';
                    UPDATE video_ai_job_items SET status='RUNNING' WHERE job_id='{job_id}';
                    UPDATE videos SET ai_status='RUNNING' WHERE id={video_id};
                    """.encode())
                compose("restart", "backend")
                compose("up", "-d", "--wait", "--wait-timeout", "180", "--no-build")
                for _ in range(40):
                    pending = api("GET", path).json()
                    if pending["status"] == "QUEUED":
                        break
                    time.sleep(1)
                assert pending["status"] == "QUEUED" and pending["attempts"] == 1
                recovered = compose("exec", "-T", "postgres", "psql", "-XAt", "-U", "melltok", "-d", "melltok",
                                    "-c", f"SELECT status || ':' || (SELECT ai_status FROM videos WHERE id={video_id}) "
                                          f"FROM video_ai_job_items WHERE job_id='{job_id}'",
                                    stdout=subprocess.PIPE).stdout.decode().strip()
                assert recovered == "PENDING:PENDING", recovered
                print("V24 persisted expired lease returned to QUEUED after backend restart.")
            if args.import_check:
                compose("run", "--rm", "-T", "--no-deps", "-e", "TELEGRAM_CHAT=melltok_synthetic",
                        "-e", "TELEGRAM_API_ID=", "-e", "TELEGRAM_API_HASH=", "--entrypoint", "python",
                        "telegram-importer", "-B", "-", input=(ROOT / "scripts/cloud-import-fixture.py").read_bytes(),
                        timeout=900)
                rows = api("GET", "admin/videos", params={"status":"QUARANTINED", "size":100}).json()["items"]
                imported = next(v for v in rows if v["telegramMessageId"] == 3801)
                imported_id = int(imported["id"])
                assert imported["sourceAuthor"] == "Synthetic creator" and imported["publicationRights"] == "UNKNOWN"
                assert imported["uploadReview"] == "PENDING" and imported["aiStatus"] == "PENDING"
                assert imported["previewUrl"] and imported["thumbnailSheetUrl"]
                assert all(v["telegramMessageId"] not in (3802, 3803, 3804) for v in rows)
                for suffix in ("file", "preview", "thumbnail-sheet"):
                    assert client.get(origin + f"/api/videos/{imported_id}/{suffix}", timeout=15).status_code == 404
                assert client.patch(origin + f"/api/admin/videos/{imported_id}/status", json={"status":"ACTIVE"}, timeout=30).status_code == 409
                assert client.post(origin + f"/api/admin/videos/{imported_id}/upload-approval",
                                   json={"reviewed": True, "acceptWarnings": True}, timeout=30).status_code == 409
                grant = api("POST", f"admin/videos/{imported_id}/media-access").json()
                for key in ("previewUrl", "thumbnailSheetUrl"):
                    jpeg = client.get(origin + grant[key], timeout=30)
                    assert jpeg.status_code == 200 and jpeg.content.startswith(b"\xff\xd8")
                assert not client.post(origin + "/internal", json={}, timeout=10).ok
                approved_import = api("POST", f"admin/videos/{imported_id}/upload-approval",
                                      json={"reviewed": True, "acceptWarnings": True, "publicationAuthorized": True}).json()
                assert approved_import["status"] == "ACTIVE" and approved_import["publicationRights"] == "AUTHORIZED"
                media = api("GET", f"videos/{imported_id}/file", headers={"Range":"bytes=0-63"})
                assert media.status_code == 206 and len(media.content) == 64
                for suffix in ("preview", "thumbnail-sheet"):
                    assert requests.get(origin + f"/api/videos/{imported_id}/{suffix}", timeout=15).content.startswith(b"\xff\xd8")
                public = requests.get(origin + f"/api/videos/{imported_id}", timeout=15).json()
                assert "publicationRights" not in public and "sourceAuthor" not in public
                def queued_import():
                    sql = ("SELECT j.status || ':' || COALESCE(j.requested_by::text,'system') || ':' || i.status "
                           "FROM video_ai_job_items i JOIN video_ai_jobs j ON j.id=i.job_id "
                           f"WHERE i.video_id={imported_id}")
                    return compose("exec", "-T", "postgres", "psql", "-XAt", "-U", "melltok", "-d", "melltok",
                                   "-c", sql, stdout=subprocess.PIPE).stdout.decode().strip()
                assert queued_import() == "QUEUED:system:PENDING"
                compose("restart", "backend")
                compose("up", "-d", "--wait", "--wait-timeout", "180", "--no-build")
                assert queued_import() == "QUEUED:system:PENDING"
                assert api("GET", f"videos/{imported_id}/file", headers={"Range":"bytes=0-63"}).content == media.content
                print("Stage 38 cloud import: private quarantine, explicit rights, preview, timeline, Range and waiting job survived restart.")
            print("Cloud smoke: frontend, login, upload/quarantine, feed, text search, Range, favorites, disabled services and durable QUEUED job passed.")
        finally:
            if args.import_check:
                compose("--profile", "importer", "down", "-v")
            else:
                compose("down", "-v")


if __name__ == "__main__":
    main()
