import asyncio
import hmac
import threading
import time
from contextlib import closing

from flask import Flask, jsonify, request
from prometheus_client import CONTENT_TYPE_LATEST, generate_latest
from werkzeug.exceptions import HTTPException

from common import (
    AUTO_IMPORT_ENABLED,
    AUTO_IMPORT_INTERVAL_SECONDS,
    CHAT_ID,
    IMPORT_LIMIT_PER_RUN,
    IMPORT_TOKEN,
    MAX_STORAGE_BYTES,
    MIN_FREE_STORAGE_BYTES,
    STATE_DB,
    VIDEO_DIR,
    db,
    paused_state,
    logger,
    validate_config,
)
from importer import analyze_existing_items, cleanup_temporary_files, run_import
from analysis import model_health
from storage import status as storage_status

app = Flask(__name__)


def authorized() -> bool:
    supplied = request.headers.get("X-Import-Token", "")
    return bool(IMPORT_TOKEN) and hmac.compare_digest(supplied.encode(), IMPORT_TOKEN.encode())


@app.before_request
def protect_internal_endpoints():
    if request.path not in {"/health", "/metrics"} and not authorized():
        return jsonify({"status": "error", "error": "unauthorized"}), 401


@app.errorhandler(Exception)
def unexpected(error):
    if isinstance(error, HTTPException):
        return jsonify({"status": "error", "error": error.description}), error.code
    logger.exception("request failed", extra={"operation": request.path})
    return jsonify({"status": "error", "error": "internal importer error"}), 500


@app.get("/health")
def health():
    config_error = None
    paused = required = 0
    try:
        validate_config(require_telegram=False)
        with closing(db()) as connection:
            failed = connection.execute("SELECT count(*) FROM import_jobs WHERE status = 'FAILED'").fetchone()[0]
            processing = connection.execute("SELECT count(*) FROM import_jobs WHERE status IN ('DOWNLOADING', 'PROCESSING')").fetchone()[0]
            paused, required = paused_state(connection)
    except Exception as exc:
        config_error, failed, processing = str(exc), 0, 0
    capacity = storage_status(VIDEO_DIR, MAX_STORAGE_BYTES, MIN_FREE_STORAGE_BYTES, required)
    return jsonify({
        **capacity,
        "status": "ok" if config_error is None else "degraded",
        "chatConfigured": bool(CHAT_ID),
        "database": str(STATE_DB),
        "videoDirectory": str(VIDEO_DIR),
        "pausedJobs": paused,
        "requiredBytes": required,
        "failedJobs": failed,
        "processingJobs": processing,
        "autoImportEnabled": AUTO_IMPORT_ENABLED,
        "configError": config_error,
    })


@app.get("/ai/health")
def ai_health():
    return jsonify(model_health())


@app.get("/metrics")
def metrics():
    return app.response_class(generate_latest(), mimetype=CONTENT_TYPE_LATEST)


def import_body(default_limit=20):
    body = request.get_json(silent=True) or {}
    if not isinstance(body, dict):
        return None, None, (jsonify({"status": "error", "error": "body must be an object"}), 400)
    try:
        limit = min(max(1, int(body.get("limit") or default_limit)), IMPORT_LIMIT_PER_RUN)
    except (TypeError, ValueError):
        return None, None, (jsonify({"status": "error", "error": "limit must be numeric"}), 400)
    mode = str(body.get("mode") or "incremental").lower()
    if mode not in {"incremental", "full"}:
        return None, None, (jsonify({"status": "error", "error": "unknown import mode"}), 400)
    return limit, mode, None


@app.post("/import")
def import_endpoint():
    limit, mode, error = import_body()
    if error:
        return error
    return jsonify(asyncio.run(run_import(limit=limit, mode=mode)))


@app.post("/import/scheduled")
def scheduled_import_endpoint():
    return jsonify(asyncio.run(run_import(limit=20, mode="incremental", report_metrics=True)))


@app.post("/retry-failed")
def retry_failed_endpoint():
    limit, _, error = import_body(default_limit=50)
    if error:
        return error
    limit = min(limit, 100)
    return jsonify(asyncio.run(run_import(limit=limit, retry_failed=True, report_metrics=True)))


@app.post("/analyze-existing")
def analyze_existing_endpoint():
    videos, error = analysis_body()
    if error:
        return error
    return jsonify(analyze_existing_items(videos, reprocess=False))


@app.post("/reprocess-existing")
def reprocess_existing_endpoint():
    videos, error = analysis_body()
    if error:
        return error
    return jsonify(analyze_existing_items(videos, reprocess=True))


def analysis_body():
    body = request.get_json(silent=True)
    videos = body.get("videos") if isinstance(body, dict) else None
    if not isinstance(videos, list) or len(videos) > 100:
        return None, (jsonify({"status": "error", "error": "videos must be an array of at most 100 items"}), 400)
    for item in videos:
        if (not isinstance(item, dict) or type(item.get("id")) is not int or item["id"] <= 0
                or not isinstance(item.get("storedFileName"), str) or not item["storedFileName"]):
            return None, (jsonify({"status": "error", "error": "each video needs a positive id and storedFileName"}), 400)
    return videos, None


@app.post("/cleanup")
def cleanup_endpoint():
    return jsonify({"status": "done", "deleted": cleanup_temporary_files()})


def auto_import_loop():
    while True:
        time.sleep(AUTO_IMPORT_INTERVAL_SECONDS)
        try:
            asyncio.run(run_import(limit=20, mode="incremental", report_metrics=True))
        except Exception:
            logger.exception("automatic import failed", extra={"operation": "auto_import"})


if AUTO_IMPORT_ENABLED:
    threading.Thread(target=auto_import_loop, name="telegram-auto-import", daemon=True).start()


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8090, threaded=True)
