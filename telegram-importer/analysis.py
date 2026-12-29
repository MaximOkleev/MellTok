"""Local-only topic inference. No model failure should abort a media import."""
import base64
import os
import re
import subprocess

import requests

from common import IMPORT_TOKEN, OLLAMA_MODEL, OLLAMA_URL

VISION_URL = os.getenv("SEARCH_VISION_URL", "").rstrip("/")
CHOICES = dict(zip("ABCDEFGHIJK", ("Мемы", "Игры", "Животные", "Спорт", "Музыка", "Еда",
                                    "Транспорт", "Места", "Быт", "Люди", "Другое")))
PROMPT = (
    "These are three frames of one short video. Choose its main genre. "
    "A: internet meme (joke with text captions, face cutouts on different backgrounds or a reaction edit); "
    "B: video game gameplay; C: animals; D: sports; E: concert, singing or playing music; "
    "F: food or cooking; G: vehicles; H: travel, landscapes; I: home, chores or crafts; "
    "J: people, interviews or portraits; K: unclear. Reply only with a single letter A-K."
)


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


def montage(path, duration):
    # Seek to three timestamps rather than decoding the whole file. No scratch images.
    command = ["ffmpeg", "-v", "error", "-nostdin", "-filter_complex_threads", "1"]
    filters = []
    for i, fraction in enumerate((0.16, 0.5, 0.84)):
        command.extend(["-ss", str(max(0.0, duration * fraction - 0.1)), "-protocol_whitelist",
                        "file", "-threads", "1", "-i", str(path)])
        filters.append(f"[{i}:v]scale=160:320:force_original_aspect_ratio=decrease,"
                       f"pad=160:320:(ow-iw)/2:(oh-ih)/2,setsar=1,setpts=PTS-STARTPTS[v{i}]")
    filters.append("[v0][v1][v2]hstack=inputs=3,pad=480:480:0:80")
    command.extend(["-filter_complex", ";".join(filters), "-frames:v", "1", "-c:v", "mjpeg",
                    "-q:v", "3", "-f", "image2pipe", "pipe:1"])
    return subprocess.check_output(command, timeout=30, stderr=subprocess.DEVNULL)


def result(identity, category="Другое", tags=None, confidence=0.0, error=None):
    known = category != "Другое"
    return dict(title=f"Видео #{identity}", category=category,
                tags=(tags or category.lower()) if known else "видео",
                confidence=confidence if known else 0.0, aiError=error,
                aiStatus="FAILED" if error else ("READY" if known else "UNKNOWN"))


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


def analyze(path, duration, identity):
    clip = indexed_topic(path.name)
    if clip and clip["category"] != "Другое" and clip["margin"] >= 0.035:
        return result(identity, clip["category"], clip["tags"], clip["confidence"])
    health = model_health()
    if not health["available"]:
        return result(identity, error=health["error"])
    image = clip.get("montage") if clip else None
    if not image or not isinstance(image, str):
        try:
            image = base64.b64encode(montage(path, duration or 0)).decode()
        except (OSError, subprocess.SubprocessError):
            image = None
        if not image:
            return result(identity, error="FRAMES_UNAVAILABLE")
    try:
        response = requests.post(f"{OLLAMA_URL}/api/generate", json={
            "model": OLLAMA_MODEL, "prompt": PROMPT, "images": [image],
            "stream": False, "options": {"temperature": 0, "num_predict": 4, "num_ctx": 2048},
        }, timeout=(2, 120))
        response.raise_for_status()
        answer = response.json()["response"].strip()
    except requests.RequestException:
        return result(identity, error="MODEL_ERROR")
    except (ValueError, KeyError, TypeError, AttributeError):
        return result(identity, error="INVALID_RESPONSE")
    if not re.fullmatch(r"[A-K][.)]?", answer):
        return result(identity, error="INVALID_RESPONSE")
    category = CHOICES[answer[0]]
    if clip and clip["category"] != "Другое":
        if category != clip["category"]:
            return result(identity)
        return result(identity, category, clip["tags"], max(0.65, clip["confidence"]))
    scenes = clip.get("sceneTags", []) if clip else []
    if not isinstance(scenes, list):
        scenes = []
    safe = [t for t in scenes if isinstance(t, str) and re.fullmatch(r"[а-яё-]{2,30}", t)]
    tags = ", ".join(dict.fromkeys([category.lower(), *safe[:6]]))
    return result(identity, category, tags=tags, confidence=0.55)
