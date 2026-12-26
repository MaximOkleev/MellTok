"""Run inside the disposable importer container via verify-images.py."""
import asyncio
import os
from pathlib import Path
import secrets
import subprocess
import sys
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


if sys.argv[1] == "import":
    asyncio.run(check_import())
elif sys.argv[1] == "interests":
    check_interests()
else:
    check_feed()
