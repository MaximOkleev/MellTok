import argparse
import asyncio
import base64
import hashlib
import os
import subprocess
import time
import uuid
from pathlib import Path

import requests
from prometheus_client import Counter, Histogram
from telethon.tl.types import MessageMediaDocument

from common import (
    BACKEND_URL,
    CHAT_ID,
    IMPORT_LIMIT_PER_RUN,
    IMPORT_STOP_AFTER_IMPORTED_HITS,
    IMPORT_TOKEN,
    MAX_VIDEO_SIZE_BYTES,
    MAX_STORAGE_BYTES,
    OLLAMA_MODEL,
    OLLAMA_URL,
    VIDEO_DIR,
    acquire_import_lock,
    begin_job,
    chat_ref,
    client,
    db,
    failed_message_ids,
    is_imported,
    logger,
    release_import_lock,
    safe_file_name,
    source_message_url,
    update_job,
)

ALLOWED_CATEGORIES = (
    "Мемы", "Люди", "Места", "Быт", "Еда", "Игры",
    "Животные", "Транспорт", "Спорт", "Музыка", "Другое",
)
FALLBACK_TAGS = "видео"

IMPORT_JOBS = Counter("import_jobs_total", "Telegram import jobs", ["mode"])
IMPORT_FAILED = Counter("import_jobs_failed", "Failed Telegram import jobs", ["mode"])
FFMPEG_SECONDS = Histogram("ffmpeg_processing_seconds", "FFmpeg processing time", ["operation"])
AI_SECONDS = Histogram("ai_analysis_seconds", "AI analysis time", ["operation"])

CATEGORY_RULES = {
    "Места": ("улица", "город", "парк", "станция", "платформа", "вокзал", "building", "street"),
    "Быт": ("дом", "комната", "кухня", "диван", "общага", "room", "sofa", "home"),
    "Еда": ("еда", "напиток", "молоко", "кафе", "food", "drink", "bottle"),
    "Игры": ("игра", "геймплей", "консоль", "game", "gaming"),
    "Животные": ("кот", "собака", "животное", "кошка", "cat", "dog", "animal"),
    "Транспорт": ("машина", "автобус", "поезд", "метро", "автомобиль", "car", "train", "bus"),
    "Спорт": ("спорт", "футбол", "тренировка", "матч", "sport", "football", "gym"),
    "Музыка": ("музыка", "концерт", "гитара", "песня", "music", "concert", "singing"),
    "Люди": ("люди", "человек", "мужчина", "женщина", "парень", "девушка", "people", "man", "woman"),
    "Мемы": ("мем", "прикол", "смеш", "коллаж", "скриншот", "meme", "funny", "cartoon"),
}


def normalize_category(value: str | None, confidence: float = 1.0) -> str:
    if confidence < 0.45:
        return "Другое"
    clean = (value or "").strip().lower()
    for category in ALLOWED_CATEGORIES:
        if clean == category.lower():
            return category
    return "Другое"


def normalize_tags(value) -> str:
    if isinstance(value, list):
        parts = value
    else:
        parts = str(value or "").replace(";", ",").split(",")
    result = []
    for raw in parts:
        tag = " ".join(str(raw).strip().lower().lstrip("#").split())[:30]
        if tag and tag not in result:
            result.append(tag)
    return ", ".join(result[:8]) or FALLBACK_TAGS


def get_video_meta(message):
    if not message or not message.media:
        return None
    is_video = bool(message.video)
    if isinstance(message.media, MessageMediaDocument):
        is_video = is_video or str(getattr(message.file, "mime_type", "") or "").startswith("video/")
    if not is_video:
        return None
    return {
        "duration": int(getattr(message.file, "duration", 0) or 0) or None,
        "original_name": getattr(message.file, "name", None) or f"telegram_{message.id}.mp4",
        "size": int(getattr(message.file, "size", 0) or 0),
    }


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def probe_duration(path: Path) -> int | None:
    started = time.monotonic()
    try:
        result = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", str(path)],
            capture_output=True,
            text=True,
            timeout=30,
            check=True,
        )
        return max(1, round(float(result.stdout.strip())))
    except (OSError, ValueError, subprocess.SubprocessError):
        return None
    finally:
        FFMPEG_SECONDS.labels("probe_duration").observe(time.monotonic() - started)


def make_preview(video_path: Path, identity: int | str) -> str | None:
    if not video_path.is_file() or video_path.stat().st_size <= 0:
        return None
    preview_name = f"preview_{identity}.jpg"
    preview_path = VIDEO_DIR / preview_name
    if preview_path.is_file() and preview_path.stat().st_size > 0:
        return preview_name
    temporary = VIDEO_DIR / f".{preview_name}.tmp.jpg"
    started = time.monotonic()
    try:
        result = subprocess.run(
            ["ffmpeg", "-y", "-ss", "00:00:01", "-i", str(video_path), "-frames:v", "1", "-q:v", "3", str(temporary)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            timeout=45,
        )
        if result.returncode != 0 or not temporary.is_file() or temporary.stat().st_size == 0:
            temporary.unlink(missing_ok=True)
            return None
        os.replace(temporary, preview_path)
        return preview_name
    except (OSError, subprocess.SubprocessError):
        temporary.unlink(missing_ok=True)
        logger.exception("preview generation failed", extra={"operation": "preview", "message_id": identity})
        return None
    finally:
        FFMPEG_SECONDS.labels("preview").observe(time.monotonic() - started)


def make_thumbnail_sheet(video_path: Path, identity: int | str, duration: int | None = None) -> str | None:
    if not video_path.is_file() or video_path.stat().st_size <= 0:
        return None
    sheet_name = f"thumbs_{identity}.jpg"
    sheet_path = VIDEO_DIR / sheet_name
    if sheet_path.is_file() and sheet_path.stat().st_size > 0:
        return sheet_name
    actual_duration = duration or probe_duration(video_path) or 30
    interval = max(1, actual_duration / 10)
    temporary = VIDEO_DIR / f".{sheet_name}.tmp.jpg"
    started = time.monotonic()
    try:
        result = subprocess.run(
            [
                "ffmpeg", "-y", "-i", str(video_path),
                "-vf", f"fps=1/{interval},scale=160:90:force_original_aspect_ratio=increase,crop=160:90,tile=10x1",
                "-frames:v", "1",
                "-q:v", "4",
                str(temporary),
            ],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            timeout=60,
        )
        if result.returncode != 0 or not temporary.is_file() or temporary.stat().st_size == 0:
            temporary.unlink(missing_ok=True)
            return None
        os.replace(temporary, sheet_path)
        return sheet_name
    except (OSError, subprocess.SubprocessError):
        temporary.unlink(missing_ok=True)
        logger.exception("thumbnail sheet generation failed", extra={"operation": "thumbnail_sheet", "message_id": identity})
        return None
    finally:
        FFMPEG_SECONDS.labels("thumbnail_sheet").observe(time.monotonic() - started)


def describe_preview(preview_path: Path) -> str:
    started = time.monotonic()
    try:
        image = base64.b64encode(preview_path.read_bytes()).decode("ascii")
        response = requests.post(
            f"{OLLAMA_URL}/api/generate",
            json={
                "model": OLLAMA_MODEL,
                "prompt": "Кратко опиши на русском только видимое на кадре, одним предложением до 25 слов. Без JSON и списка категорий.",
                "images": [image],
                "stream": False,
            },
            timeout=120,
        )
        response.raise_for_status()
        return " ".join(str(response.json().get("response", "")).replace("\n", " ").split())[:500]
    except (OSError, ValueError, requests.RequestException):
        logger.warning("AI description unavailable", extra={"operation": "ai"}, exc_info=True)
        return ""
    finally:
        AI_SECONDS.labels("describe_preview").observe(time.monotonic() - started)


def classify(description: str, identity: int | str):
    text = description.lower()
    matches = []
    for category, words in CATEGORY_RULES.items():
        hits = [word for word in words if word in text]
        if hits:
            matches.append((len(hits), category, hits))
    if matches:
        hits, category, words = max(matches, key=lambda item: item[0])
        confidence = min(0.95, 0.58 + hits * 0.09)
        tags = words + [category.lower()]
    else:
        category, confidence, tags = "Другое", 0.3, [FALLBACK_TAGS]
    title = description.strip(" .\"'«»")[:300] or f"Видео #{identity}"
    return {
        "title": title,
        "category": normalize_category(category, confidence),
        "tags": normalize_tags(tags),
        "confidence": round(confidence, 2),
    }


def analyze_preview(preview_file_name: str | None, identity: int | str):
    if not preview_file_name:
        return classify("", identity)
    path = (VIDEO_DIR / preview_file_name).resolve()
    if VIDEO_DIR not in path.parents or not path.is_file():
        return classify("", identity)
    return classify(describe_preview(path), identity)


def analyze_existing_items(items: list[dict], reprocess: bool = False):
    result = []
    for item in items[:100]:
        video_id = int(item.get("id"))
        stored_name = str(item.get("storedFileName") or "")
        video_path = (VIDEO_DIR / stored_name).resolve()
        if VIDEO_DIR not in video_path.parents or not video_path.is_file():
            continue
        preview_name = item.get("previewFileName")
        if reprocess or not preview_name:
            preview_name = make_preview(video_path, f"re_{video_id}_{uuid.uuid4().hex}" if reprocess else f"re_{video_id}")
        thumbnail_sheet_name = item.get("thumbnailSheetFileName")
        duration = probe_duration(video_path)
        if reprocess or not thumbnail_sheet_name:
            thumbnail_sheet_name = make_thumbnail_sheet(video_path, f"re_{video_id}_{uuid.uuid4().hex}" if reprocess else f"re_{video_id}", duration)
        metadata = analyze_preview(preview_name, item.get("telegramMessageId") or video_id)
        result.append({
            "id": video_id,
            "category": metadata["category"],
            "tags": metadata["tags"],
            "confidence": metadata["confidence"],
            "previewFileName": preview_name,
            "thumbnailSheetFileName": thumbnail_sheet_name,
            "durationSec": duration,
        })
    return {"status": "done", "analyzed": len(result), "videos": result}


def send_to_backend(message_id: int, stored_name: str, meta: dict, preview_name: str | None, thumbnail_sheet_name: str | None, metadata: dict, file_hash: str, size: int):
    response = requests.post(
        f"{BACKEND_URL}/internal",
        json={
            "telegramMessageId": message_id,
            "storedFileName": stored_name,
            "originalFileName": meta["original_name"],
            "sourceChatId": str(CHAT_ID),
            "sourceMessageUrl": source_message_url(message_id),
            "sizeBytes": size,
            "durationSec": meta.get("duration"),
            "previewFileName": preview_name,
            "thumbnailSheetFileName": thumbnail_sheet_name,
            "caption": metadata["title"],
            "category": metadata["category"],
            "tags": metadata["tags"],
            "fileHash": file_hash,
            "aiConfidence": metadata["confidence"],
        },
        headers={"X-Import-Token": IMPORT_TOKEN},
        timeout=90,
    )
    response.raise_for_status()
    return response.json()


async def process_message(conn, message, counters: dict):
    meta = get_video_meta(message)
    if not meta:
        return False
    stored_name = safe_file_name(message.id, meta["original_name"])
    file_path = VIDEO_DIR / stored_name
    part_path = VIDEO_DIR / f".{stored_name}.part"
    # Record failures even when validation fails before downloading.
    begin_job(conn, message.id, stored_name)
    if file_path.is_symlink():
        raise ValueError("unexpected link in video storage")
    new_file = not file_path.exists()
    needs_download = not file_path.is_file() or file_path.stat().st_size == 0
    if meta["size"] and meta["size"] > MAX_VIDEO_SIZE_BYTES:
        raise ValueError(f"video exceeds MAX_VIDEO_SIZE_MB ({meta['size']} bytes)")
    if meta["size"] and needs_download:
        free = __import__("shutil").disk_usage(VIDEO_DIR).free
        if meta["size"] > free:
            raise ValueError("not enough free disk space")
        if MAX_STORAGE_BYTES > 0:
            used = sum(path.stat().st_size for path in VIDEO_DIR.iterdir() if path.is_file())
            if used + meta["size"] > MAX_STORAGE_BYTES:
                raise ValueError("video storage quota exceeded")
    if needs_download:
        part_path.unlink(missing_ok=True)
        try:
            await message.download_media(file=str(part_path))
            if not part_path.is_file() or part_path.stat().st_size == 0:
                raise RuntimeError("Telegram returned an empty file")
            if part_path.stat().st_size > MAX_VIDEO_SIZE_BYTES:
                raise ValueError("downloaded video exceeds MAX_VIDEO_SIZE_MB")
            if MAX_STORAGE_BYTES > 0:
                used = sum(path.stat().st_size for path in VIDEO_DIR.iterdir() if path.is_file())
                if used > MAX_STORAGE_BYTES:
                    raise ValueError("video storage quota exceeded")
            os.replace(part_path, file_path)
        finally:
            # Includes network errors and asyncio cancellation.
            part_path.unlink(missing_ok=True)
        counters["downloaded"] += 1
    size = file_path.stat().st_size
    if size > MAX_VIDEO_SIZE_BYTES:
        raise ValueError("stored video exceeds MAX_VIDEO_SIZE_MB")
    file_hash = sha256(file_path)
    update_job(conn, message.id, "PROCESSING", file_hash=file_hash, size_bytes=size)
    generated_names = (f"preview_{message.id}.jpg", f"thumbs_{message.id}.jpg")
    new_images = {name for name in generated_names if not (VIDEO_DIR / name).exists()}
    preview_name = make_preview(file_path, message.id)
    if preview_name:
        counters["previewed"] += 1
    meta["duration"] = meta.get("duration") or probe_duration(file_path)
    thumbnail_sheet_name = make_thumbnail_sheet(file_path, message.id, meta.get("duration"))
    metadata = analyze_preview(preview_name, message.id)
    backend = send_to_backend(message.id, stored_name, meta, preview_name, thumbnail_sheet_name, metadata, file_hash, size)
    # Older backends and repeat registrations only return saved=false. Keep their files.
    original = backend.get("duplicateOfFile")
    cleanup = (backend.get("saved") is False and new_file and isinstance(original, str)
               and Path(original).name == original and original != stored_name
               and (VIDEO_DIR / original).is_file())
    update_job(conn, message.id, "READY", file_name=original if cleanup else stored_name,
               file_hash=file_hash, size_bytes=size)
    if cleanup:
        # Delete only names created locally in this attempt, never paths from the response.
        for name in [stored_name, *new_images.intersection({preview_name, thumbnail_sheet_name})]:
            try:
                (VIDEO_DIR / name).unlink(missing_ok=True)
            except OSError:
                logger.warning("duplicate cleanup failed", extra={"operation": "cleanup", "message_id": message.id})
    if backend.get("saved", False):
        counters["registered"] += 1
    else:
        counters["skipped"] += 1
    return True


def report_run(result: dict):
    try:
        requests.post(
            f"{BACKEND_URL}/internal/import-runs",
            json={key: result.get(key, 0) for key in ("mode", "downloaded", "registered", "skipped", "errors", "previewed")},
            headers={"X-Import-Token": IMPORT_TOKEN},
            timeout=30,
        ).raise_for_status()
    except requests.RequestException:
        logger.warning("could not report import metrics", extra={"operation": "metrics"}, exc_info=True)


def cleanup_temporary_files(max_age_seconds: int = 86400) -> int:
    cutoff = time.time() - max_age_seconds
    deleted = 0
    for path in VIDEO_DIR.iterdir():
        if (path.name.endswith((".part", ".tmp")) or ".tmp." in path.name) and path.stat().st_mtime < cutoff:
            path.unlink(missing_ok=True)
            deleted += 1
    return deleted


async def run_import(limit=None, mode="incremental", retry_failed=False, report_metrics=False):
    max_limit = min(max(1, int(limit or IMPORT_LIMIT_PER_RUN)), IMPORT_LIMIT_PER_RUN)
    metrics_mode = "retry" if retry_failed else mode
    IMPORT_JOBS.labels(metrics_mode).inc()
    conn = db()
    if not acquire_import_lock(conn):
        conn.close()
        return {"status": "busy", "mode": mode, "downloaded": 0, "registered": 0, "skipped": 0, "previewed": 0, "errors": 0}
    counters = {"downloaded": 0, "registered": 0, "skipped": 0, "previewed": 0}
    error_details = []
    started = time.monotonic()
    try:
        cleanup_temporary_files()
        async with client() as telegram:
            entity = await telegram.get_entity(chat_ref())
            if retry_failed:
                messages = await telegram.get_messages(entity, ids=failed_message_ids(conn, max_limit))
                source = (message for message in messages if message)
            else:
                source = telegram.iter_messages(entity, limit=max_limit)
            imported_streak = 0
            async_source = source if hasattr(source, "__aiter__") else _as_async(source)
            async for message in async_source:
                meta = get_video_meta(message)
                if not meta:
                    continue
                if is_imported(conn, message.id):
                    counters["skipped"] += 1
                    imported_streak += 1
                    if mode == "incremental" and imported_streak >= IMPORT_STOP_AFTER_IMPORTED_HITS:
                        break
                    continue
                imported_streak = 0
                try:
                    await process_message(conn, message, counters)
                    logger.info("message imported", extra={"operation": "import", "message_id": message.id, "status": "READY"})
                except Exception as exc:
                    update_job(conn, message.id, "FAILED", last_error=f"{type(exc).__name__}: {exc}"[:2000])
                    error_details.append(f"message {message.id}: {type(exc).__name__}: {exc}"[:500])
                    logger.exception("message import failed", extra={"operation": "import", "message_id": message.id, "status": "FAILED"})
        result = {
            "status": "done",
            "mode": "retry" if retry_failed else mode,
            **counters,
            "errors": len(error_details),
            "errorDetails": error_details[:20],
            "durationMs": round((time.monotonic() - started) * 1000),
        }
        if report_metrics:
            report_run(result)
        if result["errors"] > 0:
            IMPORT_FAILED.labels(result["mode"]).inc(result["errors"])
        return result
    finally:
        release_import_lock(conn)
        conn.close()


async def _as_async(iterable):
    for item in iterable:
        yield item


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=None)
    parser.add_argument("--mode", choices=["incremental", "full"], default="incremental")
    parser.add_argument("--retry-failed", action="store_true")
    args = parser.parse_args()
    print(asyncio.run(run_import(args.limit, args.mode, args.retry_failed, report_metrics=True)))


if __name__ == "__main__":
    main()
