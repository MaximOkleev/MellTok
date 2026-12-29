"""Local-only topic inference. No model failure should abort a media import."""
import os

import requests

from topic_inference import CHOICES, PROMPT, ModelError, analyze_file, montage
from common import IMPORT_TOKEN, OLLAMA_MODEL, OLLAMA_URL

VISION_URL = os.getenv("SEARCH_VISION_URL", "").rstrip("/")


def model_health():
    result = dict(model=OLLAMA_MODEL, available=False, error="MODEL_UNAVAILABLE")
    if not OLLAMA_URL:
        return result
    try:
        response = requests.get(f"{OLLAMA_URL}/api/tags", timeout=(0.6, 1.5))
        response.raise_for_status()
        name = OLLAMA_MODEL if ":" in OLLAMA_MODEL else OLLAMA_MODEL + ":latest"
        found = any(isinstance(m, dict) and m.get("name") == name and not m.get("remote_host")
                    for m in response.json()["models"])
        if found and not name.lower().endswith((":cloud", "-cloud")):
            result.update(available=True, error=None)
        else:
            result["error"] = "MODEL_MISSING"
    except (requests.RequestException, ValueError, KeyError, TypeError):
        pass
    return result


def indexed_topic(name):
    if not VISION_URL:
        return None
    try:
        response = requests.post(f"{VISION_URL}/topics",
                                 json={"storedFileName": name, "includeFrames": True},
                                 headers={"X-Import-Token": IMPORT_TOKEN}, timeout=(1, 12))
        response.raise_for_status()
        data = response.json()
        if (isinstance(data, dict) and data.get("category") in CHOICES.values()
                and isinstance(data.get("tags"), str) and 0 <= data.get("confidence") <= 1
                and 0 <= data.get("margin") <= 2):
            return data
    except (requests.RequestException, TypeError, ValueError):
        pass
    return None


def generate(image):
    try:
        response = requests.post(f"{OLLAMA_URL}/api/generate", json={
            "model": OLLAMA_MODEL, "prompt": PROMPT, "images": [image],
            "stream": False, "options": {"temperature": 0, "num_predict": 4, "num_ctx": 2048},
        }, timeout=(2, 120))
        response.raise_for_status()
        return response.json()["response"].strip()
    except requests.RequestException as exc:
        raise ModelError from exc


def analyze(path, duration, identity):
    return analyze_file(path, duration, identity, indexed_topic(path.name), model_health, montage, generate)
