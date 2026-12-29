"""Run inside the disposable importer container via verify-images.py."""
import asyncio
import os
from pathlib import Path
import secrets
import subprocess
import sys
import uuid
from types import SimpleNamespace
from unittest.mock import patch

import requests

if os.getenv("VERIFY_ISOLATED") != "1" or os.getenv("TELEGRAM_CHAT") != "smoke-only" or not __debug__:
    raise SystemExit("Use verify-images.py with a fresh disposable catalog")


async def check_import():
    import analysis
    import common
    import importer

    payload = subprocess.check_output([
        "ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "color=blue:s=320x180:d=3",
        "-movflags", "frag_keyframe+empty_moov", "-f", "mp4", "pipe:1",
    ])

    async def download(file):
        Path(file).write_bytes(payload)

    meta = dict(size=len(payload), original_name="clip.mp4", duration=3)
    labels = dict(title="Sample", category="Другое", tags="видео", confidence=0.3)
    counters = dict(downloaded=0, registered=0, skipped=0, previewed=0)
    conn = common.db()
    with patch.object(importer, "get_video_meta", return_value=meta), patch.object(
            importer, "analyze_preview", return_value=labels):
        for mid in (501, 501, 502):
            message = SimpleNamespace(id=mid, download_media=download)
            await importer.process_message(conn, message, counters)
    jobs = conn.execute("SELECT message_id, status, file_name FROM import_jobs ORDER BY message_id")
    assert list(map(tuple, jobs)) == [(i, "READY", "tg_501.mp4") for i in (501, 502)]
    assert counters["registered"] == 1 and counters["skipped"] == 2 and counters["downloaded"] == 2
    names = {path.name for path in importer.VIDEO_DIR.iterdir()}
    assert "preview_501.jpg" in names and not any("502" in name for name in names), names
    assert (importer.VIDEO_DIR / "tg_501.mp4").read_bytes() == payload
    assert analysis.montage(importer.VIDEO_DIR / "tg_501.mp4", 3).startswith(b"\xff\xd8")
    print("Repeat registration and duplicate download preserved one original and both job references")


def check_feed():
    client = requests.Session()
    client.headers["X-MellTok-Request"] = "1"

    def send(path, method="POST", body=None):
        response = client.request(method, "http://backend:8080/api/" + path, json=body or {}, timeout=15)
        response.raise_for_status()
        return response

    profile = send("auth/register", body=dict(username="viewer", password="A2!" + secrets.token_hex(12)))
    client.headers["X-MellTok-User"] = str(profile.json()["id"])

    def catalog(total):
        ids = []
        cursor = ""
        for number in range((total + 19) // 20):
            page = send("videos/recommended/page" + cursor).json()
            assert len(page["items"]) == min(20, total - len(ids))
            ids.extend(v["id"] for v in page["items"])
            assert page["hasMore"] == (len(ids) < total)
            cursor = f"?sessionId={page['sessionId']}&page={number + 1}"
        assert len(set(ids)) == len(ids) == total
        return ids

    before = catalog(250)
    target = before[0]
    path = f"videos/{target}/not-interested"
    send(path)
    assert set(catalog(249)) == set(before) - {target}
    send(path, "DELETE")
    assert set(catalog(250)) == set(before)
    print("PostgreSQL recommendations before hide / after hide / after undo: 20 / 20 / 20")


def check_interests():
    client = requests.Session()
    client.headers["X-MellTok-Request"] = "1"
    base = "http://backend:8080/api/"
    profile = client.post(base + "auth/register", timeout=15, json=dict(
        username="interests", password="A2!" + secrets.token_hex(12)))
    profile.raise_for_status()
    client.headers["X-MellTok-User"] = str(profile.json()["id"])
    for pair in (["Спорт", "Игры"], ["Еда", "Животные"]):
        client.put(base + "me/interests", json={"interests": pair}, timeout=15).raise_for_status()
        response = client.post(base + "videos/recommended/page", json={}, timeout=15)
        response.raise_for_status()
        page = response.json()["items"]
        assert len(page) == 20
        assert {v["tags"] for v in page[:2]} == {topic.lower() for topic in pair}
    print("Selected topics changed the first two results on PostgreSQL")


BASE = "http://backend:8080/api/"


def login(username, password, register=False):
    client = requests.Session()
    client.headers["X-MellTok-Request"] = "1"
    response = client.post(BASE + ("auth/register" if register else "auth/login"),
                           json=dict(username=username, password=password), timeout=15)
    response.raise_for_status()
    client.headers["X-MellTok-User"] = str(response.json()["id"])
    assert "HttpOnly" in response.headers["Set-Cookie"]
    return client


def check_analytics():
    admin = login("smoke-admin", os.environ["VERIFY_ADMIN_PASSWORD"])

    def get(path, **params):
        response = admin.get(BASE + path, params=params, timeout=15)
        response.raise_for_status()
        return response.json()

    for tag in ("СПОРТ", "тег_1%"):
        page = get("videos/search", tag=tag, sort="rating")
        assert page["total"] == 1 and page["items"][0]["id"] == 1
        assert [x["id"] for x in get("videos/tag", tag=tag)] == [1]
    stats = get("admin/stats")
    assert stats["videos"] == 250 and stats["favorites"] == 2 and stats["views"] == 1
    assert stats["sessions"] == {"sessions": 1, "videosPerSession": 2, "averageDurationSec": 600}
    assert stats["topByRating"][0]["rating"] == 14
    control = next(row for row in get("admin/stats/categories") if row["name"] == "Контроль")
    assert control["videos"] == 1 and control["favorites"] == 2 and control["averageRating"] == 14
    assert control["averageProgressPercent"] == 40
    print("PostgreSQL: literal tags, rating, watched time, distinct counts and session gaps passed")


def check_sessions():
    auth = BASE + "auth/"
    pw = "Test1!" + secrets.token_hex(12)
    first, second = login("device", pw, True), login("device", pw)
    assert first.get(auth + "me", timeout=10).json()["expiresAt"] > 0
    sessions = first.get(auth + "sessions", timeout=10).json()
    assert len(sessions) == 2 and sum(s["current"] for s in sessions) == 1
    before = first.cookies.copy()
    assert first.post(auth + "logout", timeout=10).status_code == 204
    # The server must reject the old cookie even if the client kept it.
    assert requests.get(auth + "me", cookies=before, timeout=10).status_code == 401
    assert second.get(auth + "me", timeout=10).status_code == 200
    third = login("device", pw)
    to_close = next(s["id"] for s in second.get(auth + "sessions", timeout=10).json() if not s["current"])
    assert second.delete(auth + "sessions/" + to_close, timeout=10).status_code == 204
    assert third.get(auth + "me", timeout=10).status_code == 401
    fourth = login("device", pw)
    before = second.cookies.copy()
    change = second.post(auth + "change-password", timeout=15,
                         json=dict(oldPassword=pw, newPassword="Test2!" + secrets.token_hex(12)))
    change.raise_for_status()
    assert requests.get(auth + "me", cookies=before, timeout=10).status_code == 401
    assert fourth.get(auth + "me", timeout=10).status_code == 401
    assert second.get(auth + "me", timeout=10).status_code == 200
    assert len(second.get(auth + "sessions", timeout=10).json()) == 1
    print("PostgreSQL: logout, remote revocation, rotation and independent sessions passed")


def check_exposure():
    client = login("exposure", "Test1!" + secrets.token_hex(12), True)
    page = client.post(BASE + "videos/recommended/page", json={}, timeout=10).json()
    item = next(v for v in page["items"] if v["id"] != 1)
    url = BASE + "videos/" + str(item["id"])
    for watched in (2, 4):
        event = str(uuid.uuid4())
        params = dict(surface="recommended", sessionId=page["sessionId"], eventId=event)
        if watched == 2:
            client.post(url + "/impression", params=params, timeout=10).raise_for_status()
        client.post(url + "/progress", json=dict(positionSec=watched, watchedSec=watched,
                    impressionId=event, impressionSurface="recommended", impressionSession=page["sessionId"]),
                    timeout=10).raise_for_status()
        client.post(url + "/impression", params=params, timeout=10).raise_for_status()
    print("Two recommendation impressions including retries and progress arriving first")


async def check_capacity():
    import common
    import importer
    import storage

    admin = login("smoke-admin", os.environ["VERIFY_ADMIN_PASSWORD"])
    original = (common.VIDEO_DIR / "tg_501.mp4").read_bytes()
    quota = common.MAX_STORAGE_BYTES
    floor = common.MIN_FREE_STORAGE_BYTES
    assert quota == floor == 1048576
    available = storage.status(common.VIDEO_DIR, quota, floor)["availableBytes"]
    assert available > len(original)

    def upload():
        return admin.post(BASE + "admin/videos/upload", timeout=360,
                          files={"file": ("sample.mp4", original + b"test", "video/mp4")})

    async def download(file):
        file.write(original[:512])
        file.flush()
        local = storage.status(common.VIDEO_DIR, quota, floor)
        assert local["reservedBytes"] == available - 512 and local["availableBytes"] == 0
        # A real multipart upload races with a partially written Telegram download.
        denied = upload()
        assert denied.status_code == 507 and denied.json()["code"] == "STORAGE_QUOTA", denied.status_code
        playable = admin.get(BASE + "videos/1/file", headers={"Range": "bytes=0-63"}, timeout=10)
        assert playable.status_code == 206 and playable.content == original[:64]
        file.write(original[512:])

    meta = dict(size=available, original_name="clip.mp4", duration=3)
    labels = dict(title="Repeat", category="Другое", tags="видео", confidence=0.3)
    with patch.object(importer, "get_video_meta", return_value=meta), patch.object(
            importer, "analyze_preview", return_value=labels):
        await importer.process_message(common.db(), SimpleNamespace(id=503, download_media=download),
                                       dict(downloaded=0, registered=0, skipped=0, previewed=0))
    assert storage.status(common.VIDEO_DIR, quota, floor)["reservedBytes"] == 0
    if "hardened" in sys.argv:
        before = set(common.VIDEO_DIR.glob("upload_*"))
        broken = admin.post(BASE + "admin/videos/upload", timeout=360,
                            files={"file": ("bad.mp4", original[:32], "video/mp4")})
        assert broken.status_code in (400, 422), broken.status_code
        assert set(common.VIDEO_DIR.glob("upload_*")) == before
    uploaded = upload()
    uploaded.raise_for_status()
    if "hardened" in sys.argv:
        assert uploaded.json()["status"] == "QUARANTINED"
        audit = admin.get(BASE + "admin/users/audit", timeout=10).json()
        assert audit[0]["action"] == "VIDEO_UPLOAD" and audit[0]["targetId"] == uploaded.json()["id"]
        print("Isolated decode rejected truncated MP4 and quarantined valid MP4")
    assert not list(common.VIDEO_DIR.glob(".*.part*"))
    print("Shared capacity: partial Telegram write, admin HTTP 507, playback 206, retry passed")


if sys.argv[1] == "import":
    asyncio.run(check_import())
elif sys.argv[1] == "sessions":
    check_sessions()
elif sys.argv[1] == "exposure":
    check_exposure()
elif sys.argv[1] == "capacity":
    asyncio.run(check_capacity())
elif sys.argv[1] == "interests":
    check_interests()
elif sys.argv[1] == "analytics":
    check_analytics()
else:
    check_feed()
