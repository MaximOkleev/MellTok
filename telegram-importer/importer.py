import argparse
import asyncio
import subprocess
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
    OLLAMA_URL,
    OLLAMA_MODEL,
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

        return {
            "duration": duration,
            "original_name": original_name or f"telegram_{message.id}.mp4"
        }

    if isinstance(message.media, MessageMediaDocument):
        mime = getattr(message.file, "mime_type", "") or ""
        if mime.startswith("video/"):
            original_name = getattr(message.file, "name", None) or f"telegram_{message.id}.mp4"
            return {
                "duration": None,
                "original_name": original_name
            }

    return None


def make_preview(video_path: Path, message_id: int) -> str | None:
    if not video_path.exists() or video_path.stat().st_size <= 0:
        return None

    preview_name = f"preview_{message_id}.jpg"
    preview_path = VIDEO_DIR / preview_name

    if preview_path.exists() and preview_path.stat().st_size > 0:
        return preview_name

    cmd = [
        "ffmpeg",
        "-y",
        "-ss", "00:00:01",
        "-i", str(video_path),
        "-frames:v", "1",
        "-q:v", "3",
        str(preview_path),
    ]

    try:
        result = subprocess.run(
            cmd,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            text=True,
            timeout=30,
        )

        if result.returncode != 0:
            print(f"Preview failed for {video_path}: {result.stderr[-500:]}")
            return None

        if preview_path.exists() and preview_path.stat().st_size > 0:
            return preview_name

        return None
    except Exception as e:
        print(f"Preview exception for {video_path}: {type(e).__name__}: {e}")
        return None

def analyze_preview(preview_file_name: str | None, message_id: int):
    if not preview_file_name:
        return {
            "title": f"Видео из Telegram #{message_id}",
            "category": "Другое",
            "tags": "telegram, видео"
        }

    preview_path = VIDEO_DIR / preview_file_name

    if not preview_path.exists():
        return {
            "title": f"Видео из Telegram #{message_id}",
            "category": "Другое",
            "tags": "telegram, видео"
        }

    try:
        import base64
        import json

        image_base64 = base64.b64encode(preview_path.read_bytes()).decode("utf-8")

        prompt = """
Ты анализируешь превью видео.

Верни строго JSON без markdown:
{
  "title": "короткое русское название видео до 60 символов",
  "category": "одна категория: Мемы, Игры, Новости, Музыка, Спорт, Животные, Люди, Еда, Путешествия, Другое",
  "tags": "3-6 тегов через запятую на русском"
}
"""

        response = requests.post(
            f"{OLLAMA_URL}/api/generate",
            json={
                "model": OLLAMA_MODEL,
                "prompt": prompt,
                "images": [image_base64],
                "stream": False
            },
            timeout=120
        )

        response.raise_for_status()

        text = response.json().get("response", "").strip()
        print("OLLAMA RAW RESPONSE:", text[:1000])
        start = text.find("{")
        end = text.rfind("}")

        if start >= 0 and end > start:
            parsed = json.loads(text[start:end + 1])
            return {
                "title": str(parsed.get("title") or f"Видео из Telegram #{message_id}")[:80],
                "category": str(parsed.get("category") or "Другое")[:40],
                "tags": str(parsed.get("tags") or "telegram, видео")[:200],
            }

    except Exception as e:
        print(f"AI analysis failed for {preview_file_name}: {type(e).__name__}: {e}")

    return {
        "title": f"Видео из Telegram #{message_id}",
        "category": "Другое",
        "tags": "telegram, видео"
    }

def send_to_backend(
        message_id,
        stored_file_name,
        original_name,
        source_chat_id,
        size_bytes,
        duration,
        preview_file_name,
        title,
        category,
        tags,
):
    url = f"{BACKEND_URL}/internal"
    payload = {
        "telegramMessageId": int(message_id),
        "storedFileName": stored_file_name,
        "originalFileName": original_name,
        "sourceChatId": str(source_chat_id),
        "sizeBytes": int(size_bytes or 0),
        "durationSec": duration,
        "previewFileName": preview_file_name,
        "caption": title,
        "category": category,
        "tags": tags,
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
    previewed = 0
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
                if not file_path.exists() or file_path.stat().st_size <= 0:
                    print(f"Downloading Telegram message {msg.id} -> {file_path}")
                    await msg.download_media(file=str(file_path))
                    downloaded += 1
                else:
                    print(f"File already exists: {file_path}")

                preview_name = make_preview(file_path, msg.id)
                if preview_name:
                    previewed += 1
                ai_meta = analyze_preview(preview_name, msg.id)

                size = file_path.stat().st_size if file_path.exists() else 0

                result = send_to_backend(
                    message_id=msg.id,
                    stored_file_name=stored_name,
                    original_name=meta["original_name"],
                    source_chat_id=CHAT_ID,
                    size_bytes=size,
                    duration=meta["duration"],
                    preview_file_name=preview_name,
                    title=ai_meta["title"],
                    category=ai_meta["category"],
                    tags=ai_meta["tags"],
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
        "previewed": previewed,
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