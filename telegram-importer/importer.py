import argparse
import asyncio
import hashlib
import os
import re
import subprocess
import time
import uuid
from pathlib import Path

from contextlib import closing, nullcontext
import import_lease
import requests
from prometheus_client import Counter, Histogram
from telethon.tl.types import MessageMediaDocument

from analysis import analyze, review_media
from storage import DownloadSink, StoragePaused, locked, reserve, status as storage_status
from common import (
    BACKEND_URL,
    CHAT_ID,
    IMPORT_LIMIT_PER_RUN,
    IMPORT_STOP_AFTER_IMPORTED_HITS,
    IMPORT_TOKEN,
    MAX_VIDEO_SIZE_BYTES,
    MAX_STORAGE_BYTES,
    MIN_FREE_STORAGE_BYTES,
    pause_job,
    paused_message_ids,
    paused_state,
    VIDEO_DIR,
    begin_job,
    chat_ref,
    client,
    db,
    failed_message_ids,
    is_imported,
    logger,
    safe_file_name,
    source_message_url,
    update_job,
)

IMPORT_JOBS = Counter("import_jobs_total", "Telegram import jobs", ["mode"])
IMPORT_FAILED = Counter("import_jobs_failed", "Failed Telegram import jobs", ["mode"])
FFMPEG_SECONDS = Histogram("ffmpeg_processing_seconds", "FFmpeg processing time", ["operation"])
AI_SECONDS = Histogram("ai_analysis_seconds", "AI analysis time", ["operation"])

def strict_media():
    return os.getenv("IMPORT_STRICT_MEDIA", "false").lower() in {"1", "true", "yes"}


class ImportRejected(ValueError):
    pass


def get_video_meta(message):
    if not message or not message.media:
        return None
    is_video = bool(message.video)
    if isinstance(message.media, MessageMediaDocument):
        is_video = is_video or str(getattr(message.file, "mime_type", "") or "").startswith("video/")
    if not is_video:
        return None
    forward = getattr(message, "fwd_from", None)
    author = getattr(message, "post_author", None) or getattr(forward, "from_name", None)
    return {
        "caption": str(getattr(message, "message", "") or "").strip()[:2000],
        "source_author": str(author).strip()[:255] if author else None,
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


def _make_jpeg(name, args, identity, operation, timeout, owner, created):
    target = VIDEO_DIR / name
    if not target.is_symlink() and target.is_file() and target.stat().st_size > 0:
        return name
    started = time.monotonic()
    try:
        # Encode one bounded frame into memory, then reserve its exact size.
        result = subprocess.run(
            ["ffmpeg", "-nostdin", "-v", "error", *args, "-frames:v", "1", "-q:v", "4",
             "-c:v", "mjpeg", "-f", "image2pipe", "pipe:1"],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=timeout)
        if result.returncode != 0 or not result.stdout:
            return None
        with reserve(VIDEO_DIR, len(result.stdout), MAX_STORAGE_BYTES, MIN_FREE_STORAGE_BYTES) as lease:
            with lease.path.open("xb") as stream:
                stream.write(result.stdout)
            with owner.writing() if owner else nullcontext():
                if lease.publish(target) and created is not None:
                    created.add(name)
        return name
    except (OSError, subprocess.SubprocessError):
        logger.exception("image generation failed", extra={"operation": operation, "message_id": identity})
        return None
    finally:
        FFMPEG_SECONDS.labels(operation).observe(time.monotonic() - started)


def make_preview(video_path: Path, identity: int | str, owner=None, created=None) -> str | None:
    return _make_jpeg(f"preview_{identity}.jpg", [
        "-ss", "00:00:01", "-i", str(video_path),
        "-vf", "scale='min(iw,1920)':'min(ih,1920)':force_original_aspect_ratio=decrease"
    ], identity, "preview", 45, owner, created)


def make_thumbnail_sheet(video_path: Path, identity: int | str, duration: int | None = None, owner=None, created=None) -> str | None:
    interval = max(1, (duration or probe_duration(video_path) or 30) / 10)
    return _make_jpeg(f"thumbs_{identity}.jpg", [
        "-i", str(video_path),
        "-vf", f"fps=1/{interval},scale=160:90:force_original_aspect_ratio=increase,crop=160:90,tile=10x1"
    ], identity, "thumbnail_sheet", 60, owner, created)


def _rollback_partial(names, error):
    # Before registration only. Never remove previously stored media on a failed retry.
    with locked(VIDEO_DIR):
        for name in names:
            path = VIDEO_DIR / name
            if path.is_file() and not path.is_symlink():
                error.required += path.stat().st_size
                path.unlink()


def analyze_preview(video_path, identity, duration=None):
    with AI_SECONDS.labels("topics").time():
        return analyze(video_path, duration, identity)


def import_metadata(video_path, identity, duration=None):
    if os.getenv("IMPORT_AI_ENABLED", "true").lower() in {"1", "true", "yes"}:
        return analyze_preview(video_path, identity, duration)
    return dict(title=f"Видео #{identity}", category=None, tags=None, confidence=None)


def analyze_existing_items(items: list[dict], reprocess: bool = False):
    result = []
    for item in items[:100]:
        video_id = int(item.get("id"))
        stored_name = str(item.get("storedFileName") or "")
        video_path = (VIDEO_DIR / stored_name).resolve()
        if VIDEO_DIR not in video_path.parents or not video_path.is_file():
            continue
        duration = probe_duration(video_path)
        preview_name = item.get("previewFileName")
        thumbnail_sheet_name = item.get("thumbnailSheetFileName")
        identity = f"re_{video_id}_{uuid.uuid4().hex}"
        try:
            if reprocess or not preview_name:
                preview_name = make_preview(video_path, identity)
            if reprocess or not thumbnail_sheet_name:
                thumbnail_sheet_name = make_thumbnail_sheet(video_path, identity, duration)
        except StoragePaused as exc:
            _rollback_partial({f"preview_{identity}.jpg", f"thumbs_{identity}.jpg"}, exc)
            result.append({"id": video_id, "aiStatus": "FAILED", "aiError": f"STORAGE_{exc.reason.upper()}"})
            continue
        metadata = analyze_preview(video_path, item.get("telegramMessageId") or video_id, duration)
        result.append({
            "id": video_id,
            "category": metadata["category"],
            "aiStatus": metadata.get("aiStatus"),
            "aiError": metadata.get("aiError"),
            "tags": metadata["tags"],
            "confidence": metadata["confidence"],
            "previewFileName": preview_name,
            "thumbnailSheetFileName": thumbnail_sheet_name,
            "durationSec": duration,
            **({"contentReview": review_media(video_path, duration)} if item.get("reviewRequired") is True else {}),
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
            "sourceAuthor": meta.get("source_author"),
            "sizeBytes": size,
            "durationSec": meta.get("duration"),
            "previewFileName": preview_name,
            "thumbnailSheetFileName": thumbnail_sheet_name,
            "caption": metadata["title"],
            "category": metadata["category"],
            "aiStatus": metadata.get("aiStatus"),
            "aiError": metadata.get("aiError"),
            "tags": metadata["tags"],
            "fileHash": file_hash,
            "aiConfidence": metadata["confidence"],
        },
        headers={"X-Import-Token": IMPORT_TOKEN},
        timeout=(10, 450) if strict_media() else 90,
        allow_redirects=False,
    )
    if response.is_redirect:
        raise RuntimeError("Unexpected backend redirect")
    if strict_media() and response.status_code in (400, 507):
        try:
            code = response.json().get("code")
        except (ValueError, AttributeError):
            code = None
        if response.status_code == 507 and code in ("STORAGE_QUOTA", "STORAGE_DISK_RESERVE"):
            raise StoragePaused(code.removeprefix("STORAGE_").lower(), size)
        if code in ("AV_BLOCKED", "INVALID_MEDIA", "DURATION_LIMIT", "RESOLUTION_LIMIT", "SIZE_LIMIT"):
            raise ImportRejected(code)
    response.raise_for_status()
    return response.json()


async def process_message(conn, message, counters: dict, owner=None):
    if owner is None:
        # Standalone import callers (including the cloud fixture) need the same fencing.
        acquired = import_lease.acquire(conn)
        if acquired is None:
            raise import_lease.LeaseLost("Another import is running")
        with acquired:
            return await process_message(conn, message, counters, acquired)
    owner.check()
    meta = get_video_meta(message)
    if not meta:
        return False
    stored_name = safe_file_name(message.id, meta["original_name"])
    file_path = VIDEO_DIR / stored_name
    if is_imported(conn, message.id):
        counters["skipped"] += 1
        return True
    previous = conn.execute("SELECT file_name,file_hash,size_bytes FROM import_jobs WHERE message_id=?",
                            (message.id,)).fetchone()
    if previous and previous["file_name"] != stored_name:
        raise ValueError("Stored name changed since previous import attempt")
    with owner.writing():
        begin_job(conn, message.id, stored_name)
    if file_path.is_symlink():
        raise ValueError("unexpected link in video storage")
    new_file = False
    needs_download = not file_path.is_file() or file_path.stat().st_size == 0
    strict = strict_media()
    if meta["size"] and meta["size"] > MAX_VIDEO_SIZE_BYTES:
        raise ValueError(f"video exceeds MAX_VIDEO_SIZE_MB ({meta['size']} bytes)")
    if needs_download:
        with reserve(VIDEO_DIR, meta["size"] or MAX_VIDEO_SIZE_BYTES, MAX_STORAGE_BYTES,
                     MIN_FREE_STORAGE_BYTES) as lease:
            with lease.path.open("xb") as output:
                await message.download_media(file=DownloadSink(lease, output, owner.check))
            actual = lease.path.stat().st_size
            if actual == 0:
                raise RuntimeError("Telegram returned an empty file")
            if actual > MAX_VIDEO_SIZE_BYTES:
                raise ValueError("downloaded video exceeds MAX_VIDEO_SIZE_MB")
            if strict and meta["size"] and actual != meta["size"]:
                raise ValueError("Telegram download length differs from declared size")
            with owner.writing():
                new_file = lease.publish(file_path)
        counters["downloaded"] += 1
    size = file_path.stat().st_size
    if size > MAX_VIDEO_SIZE_BYTES:
        raise ValueError("stored video exceeds MAX_VIDEO_SIZE_MB")
    if strict and meta["size"] and size != meta["size"]:
        raise ValueError("Stored file length differs from Telegram declared size")
    file_hash = sha256(file_path)
    if previous and previous["file_hash"] and (previous["file_hash"], previous["size_bytes"]) != (file_hash, size):
        raise ValueError("Stored media differs from previous import receipt")
    with owner.writing():
        update_job(conn, message.id, "PROCESSING", file_hash=file_hash, size_bytes=size)
    new_images = set()
    if strict:
        # The networkless scanner on the server is the first component to decode new media.
        preview_name = thumbnail_sheet_name = None
        metadata = dict(title=meta.get("caption") or f"Видео #{message.id}", category=None, tags=None, confidence=None)
    else:
        try:
            preview_name = make_preview(file_path, message.id, owner, new_images)
            if preview_name:
                counters["previewed"] += 1
            meta["duration"] = meta.get("duration") or probe_duration(file_path)
            thumbnail_sheet_name = make_thumbnail_sheet(file_path, message.id, meta.get("duration"), owner, new_images)
        except StoragePaused as exc:
            with owner.writing():
                _rollback_partial(new_images | ({stored_name} if new_file else set()), exc)
            raise
        metadata = import_metadata(file_path, message.id, meta["duration"])
    try:
        owner.check()
        backend = send_to_backend(message.id, stored_name, meta, preview_name, thumbnail_sheet_name, metadata, file_hash, size)
    except StoragePaused as exc:
        if strict and new_file:
            with owner.writing():
                _rollback_partial({stored_name}, exc)
        raise
    except ImportRejected:
        if strict and new_file:
            with owner.writing(), locked(VIDEO_DIR):
                if file_path.is_file() and not file_path.is_symlink() and sha256(file_path) == file_hash:
                    file_path.unlink()
        raise
    owner.check()
    if strict and backend.get("saved") is True and backend.get("video", {}).get("previewUrl"):
        counters["previewed"] += 1
    # Older backends and repeat registrations only return saved=false. Keep their files.
    original = backend.get("duplicateOfFile")
    cleanup = (backend.get("saved") is False and isinstance(original, str)
               and Path(original).name == original and original != stored_name
               and not (VIDEO_DIR / original).is_symlink() and (VIDEO_DIR / original).is_file()
               and sha256(VIDEO_DIR / original) == file_hash)
    with owner.writing():
        update_job(conn, message.id, "READY", file_name=original if cleanup else stored_name,
               file_hash=file_hash, size_bytes=size)
    if cleanup:
        # Delete only names created locally in this attempt, never paths from the response.
        for name in ([stored_name] if new_file else []) + list(new_images.intersection({preview_name, thumbnail_sheet_name})):
            try:
                with owner.writing():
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
    # Only the shared reservation protocol creates these disposable partials.
    # Unknown files and a partial with any reservation remain for manual review.
    with locked(VIDEO_DIR):
        for path in VIDEO_DIR.iterdir():
            if (re.fullmatch(r"\.[a-f0-9]{32}\.part", path.name)
                    and path.is_file() and not path.is_symlink() and path.stat().st_mtime < cutoff
                    and not any(VIDEO_DIR.glob(path.name + ".reserve-*"))):
                path.unlink(missing_ok=True)
                deleted += 1
    return deleted


async def run_import(limit=None, mode="incremental", retry_failed=False, report_metrics=False):
    max_limit = min(max(1, int(limit or IMPORT_LIMIT_PER_RUN)), IMPORT_LIMIT_PER_RUN)
    metrics_mode = "retry" if retry_failed else mode
    IMPORT_JOBS.labels(metrics_mode).inc()
    with closing(db()) as conn:
        owner = import_lease.acquire(conn)
        if owner is None:
            return dict(status="busy", mode=mode, downloaded=0, registered=0, skipped=0, previewed=0, errors=0)
        with owner:
            return await _run_owned(conn, owner, max_limit, mode, retry_failed, report_metrics, metrics_mode)


async def _run_owned(conn, owner, max_limit, mode, retry_failed, report_metrics, metrics_mode):
    counters = {"downloaded": 0, "registered": 0, "skipped": 0, "previewed": 0}
    error_details = []
    paused = {}
    started = time.monotonic()
    try:
        owner.check()
        pending, required = paused_state(conn)
        if pending and not retry_failed:
            capacity = storage_status(VIDEO_DIR, MAX_STORAGE_BYTES, MIN_FREE_STORAGE_BYTES, required)
            if capacity["pauseReason"]:
                # Automatic runs must not repeatedly download a video that still
                # cannot fit along with its preview and timeline sheet.
                return dict(status="paused", mode=mode, **counters, errors=0, **capacity,
                            requiredBytes=required, pausedJobs=pending)
        async with client() as telegram:
            entity = await telegram.get_entity(chat_ref())
            unfinished = [row[0] for row in conn.execute(
                "SELECT message_id FROM import_jobs WHERE status IN ('DOWNLOADING','PROCESSING') "
                "ORDER BY updated_at,message_id LIMIT ?", (max_limit,))]
            source = _messages(telegram, entity, conn, max_limit, retry_failed, owner, unfinished)
            imported_streak = 0
            async for message in source:
                owner.check()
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
                    await process_message(conn, message, counters, owner)
                    if message.id in unfinished:
                        counters["recovered"] = counters.get("recovered", 0) + 1
                    logger.info("message imported", extra={"operation": "import", "message_id": message.id, "status": "READY"})
                except import_lease.LeaseLost:
                    raise
                except StoragePaused as exc:
                    with owner.writing():
                        pause_job(conn, message.id, exc.required, exc.reason)
                    paused = storage_status(VIDEO_DIR, MAX_STORAGE_BYTES, MIN_FREE_STORAGE_BYTES, exc.required)
                    paused.update(pauseReason=exc.reason, requiredBytes=exc.required, pausedJobs=paused_state(conn)[0])
                    logger.info("import paused", extra={"operation": "import", "status": exc.reason})
                    break
                except Exception as exc:
                    with owner.writing():
                        update_job(conn, message.id, "FAILED", last_error=f"{type(exc).__name__}: {exc}"[:2000])
                    error_details.append(f"message {message.id}: {type(exc).__name__}: {exc}"[:500])
                    logger.exception("message import failed", extra={"operation": "import", "message_id": message.id, "status": "FAILED"})
        result = {
            "status": "paused" if paused else "done",
            **paused,
            "mode": "retry" if retry_failed else mode,
            **counters,
            "errors": len(error_details),
            "errorDetails": error_details[:20],
            "durationMs": round((time.monotonic() - started) * 1000),
        }
        owner.check()
        if report_metrics:
            report_run(result)
        if result["errors"] > 0:
            IMPORT_FAILED.labels(result["mode"]).inc(result["errors"])
        return result
    except import_lease.LeaseLost:
        return dict(status="lease_lost", mode=mode, **counters, errors=1)


async def _messages(telegram, entity, conn, limit, retry_failed, owner, unfinished):
    deferred = failed_message_ids(conn, limit) if retry_failed else paused_message_ids(conn, limit)
    ids = list(dict.fromkeys([*unfinished, *deferred]))[:limit]
    if ids:
        messages = await telegram.get_messages(entity, ids=ids)
        fetched = set()
        for message in messages:
            if message and message.id in ids and get_video_meta(message):
                fetched.add(message.id)
                yield message
        for missing in set(ids) - fetched:
            with owner.writing():
                update_job(conn, missing, "FAILED", last_error="Telegram message no longer available")
    if not retry_failed and limit > len(ids):
        async for message in telegram.iter_messages(entity, limit=limit - len(ids)):
            if message.id not in ids:
                yield message


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=None)
    parser.add_argument("--mode", choices=["incremental", "full"], default="incremental")
    parser.add_argument("--retry-failed", action="store_true")
    args = parser.parse_args()
    print(asyncio.run(run_import(args.limit, args.mode, args.retry_failed, report_metrics=True)))


if __name__ == "__main__":
    main()
