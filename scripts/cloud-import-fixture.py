"""Synthetic Telegram-message driver for the disposable cloud smoke only."""
import asyncio
import hashlib
import subprocess
import requests
from types import SimpleNamespace
from unittest.mock import patch

import common
import importer

assert importer.strict_media(), "Strict import must be enabled"
assert common.CHAT_ID == "melltok_synthetic" and not common.API_ID and not common.API_HASH
raw = subprocess.check_output([
    "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=176x256:rate=12:duration=2",
    "-an", "-c:v", "libx264", "-threads", "1",
    "-movflags", "frag_keyframe+empty_moov", "-f", "mp4", "pipe:1"
])

def message(identity, content):
    async def download(file):
        file.write(content)
    return SimpleNamespace(
        id=identity, media=True, video=True, post_author="Synthetic creator", fwd_from=None,
        message="Synthetic Telegram clip",
        file=SimpleNamespace(name="fixture.mp4", size=len(content), duration=2),
        download_media=download
    )

async def main():
    conn = common.db()
    counters = dict(downloaded=0, registered=0, skipped=0, previewed=0)
    try:
        # A real call to importer.process_message, to backend and networkless scanner.
        first = message(3801, raw)
        assert await importer.process_message(conn, first, counters)
        assert common.is_imported(conn, 3801)
        stored = common.VIDEO_DIR / "tg_3801.mp4"
        assert hashlib.sha256(stored.read_bytes()).digest() == hashlib.sha256(raw).digest()
        payload = dict(telegramMessageId=3801, storedFileName="tg_3801.mp4",
                       sourceChatId=common.CHAT_ID, sizeBytes=len(raw), fileHash=hashlib.sha256(raw).hexdigest())
        with requests.Session() as session:
            session.trust_env = False
            url = common.BACKEND_URL + "/internal"
            def post(body, token=common.IMPORT_TOKEN):
                return session.post(url, json=body, headers={"X-Import-Token": token}, timeout=15, allow_redirects=False)
            assert post(payload, "invalid-token").status_code == 403
            assert post(payload | {"fileHash": "0"*64}).status_code == 400
            assert post(payload | {"sizeBytes": len(raw)+1}).status_code == 400
            assert post(payload | {"previewFileName": "forged.jpg"}).status_code == 400
            assert post(payload | {"sourceChatId": "other_source"}).status_code == 409
        assert await importer.process_message(conn, first, counters)
        assert await importer.process_message(conn, message(3802, raw), counters)
        assert common.is_imported(conn, 3802)
        assert not (common.VIDEO_DIR / "tg_3802.mp4").exists()
        try:
            await importer.process_message(conn, message(3803, b"not a video"), counters)
        except importer.ImportRejected as exc:
            assert str(exc) == "INVALID_MEDIA"
        else:
            raise AssertionError("Corrupt file accepted")
        assert not (common.VIDEO_DIR / "tg_3803.mp4").exists()
        with patch.object(importer, "MAX_STORAGE_BYTES", 1):
            try:
                await importer.process_message(conn, message(3804, raw), counters)
            except importer.StoragePaused:
                pass
            else:
                raise AssertionError("Quota exceeded")
        assert not (common.VIDEO_DIR / "tg_3804.mp4").exists()
        assert counters["registered"] == 1 and counters["skipped"] == 2 and counters["previewed"] == 1, counters
        print("Strict Telegram fixture: scanner, previews, retries, duplicate cleanup, corrupt rejection and quota passed")
    finally:
        conn.close()

asyncio.run(main())
