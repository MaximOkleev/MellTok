import asyncio
import traceback
from flask import Flask, jsonify, request
from common import IMPORT_TOKEN, CHAT_ID
from importer import run_import, analyze_existing_items

app = Flask(__name__)


@app.get("/health")
def health():
    return jsonify({"status": "ok", "chatConfigured": bool(CHAT_ID)})


@app.post("/import")
def import_endpoint():
    token = request.headers.get("X-Import-Token")
    if token != IMPORT_TOKEN:
        return jsonify({"status": "error", "error": "bad import token"}), 401

    body = request.get_json(silent=True) or {}
    limit = body.get("limit")
    mode = body.get("mode", "incremental")

    try:
        result = asyncio.run(run_import(limit=limit, mode=mode))
        return jsonify(result)
    except Exception as e:
        traceback.print_exc()
        return jsonify({
            "status": "error",
            "type": type(e).__name__,
            "error": str(e),
            "hint": "Check TG_API_ID, TG_API_HASH, TG_CHAT_ID and Telegram session. Run docker compose logs telegram-importer for the full traceback."
        }), 500


@app.post("/import/scheduled")
def scheduled_import_endpoint():
    token = request.headers.get("X-Import-Token")
    if token != IMPORT_TOKEN:
        return jsonify({"status": "error", "error": "bad import token"}), 401

    try:
        result = asyncio.run(run_import(limit=20, mode="incremental"))
        return jsonify(result)
    except Exception as e:
        traceback.print_exc()
        return jsonify({
            "status": "error",
            "type": type(e).__name__,
            "error": str(e)
        }), 500


@app.post("/analyze-existing")
def analyze_existing_endpoint():
    token = request.headers.get("X-Import-Token")
    if token != IMPORT_TOKEN:
        return jsonify({"status": "error", "error": "bad import token"}), 401

    body = request.get_json(silent=True) or {}
    videos = body.get("videos") or []

    try:
        return jsonify(analyze_existing_items(videos))
    except Exception as e:
        traceback.print_exc()
        return jsonify({
            "status": "error",
            "type": type(e).__name__,
            "error": str(e)
        }), 500


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8090)
