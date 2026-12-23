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
            prepare()
            index = Index(Encoder())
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
    return jsonify(ready=True, indexed=len(current.rows), total=current.total, errors=current.errors)


@app.post("/search")
def search():
    if not token or not hmac.compare_digest(token, request.headers.get("X-Import-Token", "").encode()):
        abort(403)
    body = request.get_json()
    text = body.get("query") if isinstance(body, dict) else None
    if not isinstance(text, str) or not 2 <= len(text.strip()) <= 255:
        abort(400)
    current = index
    if current is None:
        abort(503)
    return jsonify(current.search(text.strip()))


threading.Thread(target=worker, daemon=True).start()
