import argparse
import asyncio
import os
from pathlib import Path
import requests
from telethon.tl.types import MessageMediaDocument
from common import (
    BACKEND_URL,
    CHAT_ID,
    chat_ref,
    IMPORT_LIMIT_PER_RUN,
    IMPORT_STOP_AFTER_IMPORTED_HITS,
    IMPORT_TOKEN,
    VIDEO_DIR,
    client,
    db,
    is_imported,
    mark_imported,
    safe_file_name,
)


def get_video_meta(message):
    if not message or not message.media:
        return None
    if message.video:
        duration = None
        try:
            duration = int(getattr(message.video, "duration", 0) or 0)
        except Exception:
            duration = None
        original_name = None
        try:
            original_name = message.file.name
        except Exception:
            pass
        return {"duration": duration, "original_name": original_name or f"telegram_{message.id}.mp4"}
    if isinstance(message.media, MessageMediaDocument):
        mime = getattr(message.file, "mime_type", "") or ""
        if mime.startswith("video/"):
            original_name = getattr(message.file, "name", None) or f"telegram_{message.id}.mp4"
            return {"duration": None, "original_name": original_name}
    return None


def send_to_backend(message_id, stored_file_name, original_name, source_chat_id, size_bytes, duration):
    url = f"{BACKEND_URL}/internal"
    payload = {
        "telegramMessageId": int(message_id),
        "storedFileName": stored_file_name,
        "originalFileName": original_name,
        "sourceChatId": str(source_chat_id),
        "sizeBytes": int(size_bytes or 0),
        "durationSec": duration,
    }
    headers = {"X-Import-Token": IMPORT_TOKEN}
    r = requests.post(url, json=payload, headers=headers, timeout=60)
    r.raise_for_status()
    return r.json()


async def run_import(limit=None, mode="incremental"):
    entity_ref = chat_ref()

    max_limit = int(limit or IMPORT_LIMIT_PER_RUN)
    conn = db()
    c = client()

    downloaded = 0
    skipped = 0
    registered = 0
    imported_hits_in_row = 0
    errors = []

    async with c:
        entity = await c.get_entity(entity_ref)
        async for msg in c.iter_messages(entity, limit=max_limit):
            meta = get_video_meta(msg)
            if not meta:
                continue

            if is_imported(conn, msg.id):
                skipped += 1
                imported_hits_in_row += 1
                if mode == "incremental" and imported_hits_in_row >= IMPORT_STOP_AFTER_IMPORTED_HITS:
                    break
                continue

            imported_hits_in_row = 0
            stored_name = safe_file_name(msg.id, meta["original_name"])
            file_path = VIDEO_DIR / stored_name

            try:
                if not file_path.exists():
                    print(f"Downloading Telegram message {msg.id} -> {file_path}")
                    await msg.download_media(file=str(file_path))
                    downloaded += 1
                else:
                    print(f"File already exists: {file_path}")

                size = file_path.stat().st_size if file_path.exists() else 0
                result = send_to_backend(
                    message_id=msg.id,
                    stored_file_name=stored_name,
                    original_name=meta["original_name"],
                    source_chat_id=CHAT_ID,
                    size_bytes=size,
                    duration=meta["duration"],
                )
                mark_imported(conn, msg.id, stored_name)
                registered += 1
                print(f"Registered {msg.id}: {result}")
            except Exception as e:
                err = f"message {msg.id}: {type(e).__name__}: {e}"
                print("ERROR", err)
                errors.append(err)

    return {
        "status": "done",
        "mode": mode,
        "limit": max_limit,
        "downloaded": downloaded,
        "registered": registered,
        "skipped": skipped,
        "errors": errors[:20],
        "errorsCount": len(errors),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=None)
    parser.add_argument("--mode", choices=["incremental", "full"], default="incremental")
    args = parser.parse_args()
    result = asyncio.run(run_import(args.limit, args.mode))
    print(result)


if __name__ == "__main__":
    main()
