import hmac
import logging
import os
import threading
import time

from flask import Flask, abort, jsonify, request
from encoder import Encoder
from indexer import Index
from models import prepare

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 4096
token = os.environ["IMPORT_TOKEN"].encode()
index = None


def worker():
    global index
    while True:
        try:
            mode = os.getenv("SEARCH_INDEX_MODE", "full").lower()
            if mode not in ("full", "prepared"):
                raise ValueError("Invalid search index mode")
            full = mode == "full"
            prepare(with_vision=full)
            index = Index(Encoder(with_vision=full), enable_evidence=os.getenv("SEARCH_ENABLE_EVIDENCE", "true").lower() == "true",
                          allow_reindex=full)
            index.run()
        except Exception as exc:
            index = None
            logging.error("Visual search not ready (%s), retrying in one minute", type(exc).__name__)
            time.sleep(60)


@app.get("/health")
def health():
    current = index
    if current is None:
        return jsonify(ready=False), 503
    state = current.coverage()
    ready = state in ("READY", "PARTIAL")
    return jsonify(ready=ready, indexed=len(current.rows), total=current.total, errors=current.errors,
                   lastSyncAt=current.last_sync, syncMs=current.sync_ms, indexState=state,
                   indexMode="full" if current.allow_reindex else "prepared",
                   textIndexMode="starting" if current.last_sync is None else
                   ("scan" if current.postings is None else "postings")), 200 if ready else 503


@app.before_request
def authorize():
    if request.path == "/health":
        return
    if not token or not hmac.compare_digest(token, request.headers.get("X-Import-Token", "").encode()):
        abort(403)


@app.post("/topics")
def topics():
    body = request.get_json()
    name = body.get("storedFileName") if isinstance(body, dict) else None
    if not isinstance(name, str) or not 1 <= len(name) <= 255 or any(c in name for c in "/\\\0"):
        abort(400)
    current = index
    if current is None:
        abort(503)
    result = current.classify(name, fresh=True, include_frames=body.get("includeFrames") is True)
    if result is None:
        abort(404)
    return jsonify(result)


@app.post("/search")
def search():
    body = request.get_json()
    text = body.get("query") if isinstance(body, dict) else None
    if not isinstance(text, str) or not 2 <= len(text.strip()) <= 255:
        abort(400)
    current = index
    if current is None or current.coverage() not in ("READY", "PARTIAL"):
        abort(503)
    hits, stale = current.checked_search(text.strip(), include_moments=body.get("includeMoments") is True,
                                         strict=body.get("strict") is True)
    state = current.coverage()
    if state not in ("READY", "PARTIAL"):
        abort(503)
    response = jsonify(hits)
    response.headers["X-MellTok-Search-Coverage"] = "PARTIAL" if stale or state == "PARTIAL" else "EXTENDED"
    return response


threading.Thread(target=worker, daemon=True).start()
