"""Local-only Ollama adapter. No importer configuration or shared storage."""
import base64
import json
import re
import subprocess

from topic_inference import CHOICES, PROMPT, REVIEW_CHOICES, REVIEW_PROMPT, ModelError, analyze_file, montage
from transport import NETWORK, WorkerError, connect, endpoint, read_json


class Ollama:
    def __init__(self, address, model, ffmpeg):
        self.target = endpoint(address, local=True)
        self.name = model if ":" in model else model + ":latest"
        if (not re.fullmatch(r"[a-zA-Z0-9._:/-]{1,96}", self.name)
                or self.name.lower().removesuffix(":latest").endswith((":cloud", "-cloud"))):
            raise WorkerError("Требуется локальная модель")
        self.ffmpeg = ffmpeg

    def request(self, route, payload=None):
        connection = connect(self.target, 120 if payload else 5)
        try:
            connection.request("POST" if payload else "GET", "/api/" + route,
                               json.dumps(payload).encode() if payload else None,
                               {"Content-Type": "application/json"})
            response = connection.getresponse()
            if response.status != 200:
                raise ModelError()
            return read_json(response, 1024**2)
        except NETWORK as exc:
            raise ModelError() from exc
        finally:
            connection.close()

    def health(self):
        try:
            models = self.request("tags")["models"]
            for model in models:
                if model.get("name") == self.name and not model.get("remote_host") and not model.get("remote_model"):
                    return {"available": True}
            return {"available": False, "error": "MODEL_MISSING"}
        except (ModelError, ValueError, KeyError, TypeError, AttributeError):
            return {"available": False, "error": "MODEL_UNAVAILABLE"}

    def generate(self, image):
        result = self.request("generate", {
            "model": self.name, "prompt": PROMPT, "images": [image], "stream": False,
            "format": {"type": "string", "enum": list(CHOICES)},
            "options": {"temperature": 0, "num_predict": 12, "num_ctx": 2048, "num_thread": 2},
        })
        answer = json.loads(result["response"])
        if not isinstance(answer, str) or answer not in CHOICES:
            raise ValueError()
        return answer

    def frames(self, path, _duration):
        # Read container duration without requiring a second executable (ffprobe).
        info = subprocess.run([self.ffmpeg, "-nostdin", "-hide_banner", "-protocol_whitelist",
                               "file", "-format_whitelist", "mov,matroska,webm,avi", "-threads", "1",
                               "-i", str(path)], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                              timeout=15).stderr
        match = re.search(rb"Duration: (\d+):(\d+):([\d.]+)", info)
        duration = 0
        if match:
            duration = int(match[1]) * 3600 + int(match[2]) * 60 + float(match[3])
        return montage(path, duration, self.ffmpeg, restricted=True)

    def review(self, path):
        choices = REVIEW_CHOICES
        try:
            image = base64.b64encode(self.frames(path, 0)).decode()
            result = self.request("generate", {
                "model": self.name, "images": [image], "stream": False,
                "prompt": REVIEW_PROMPT,
                "format": {"type": "string", "enum": list(choices)},
                "options": {"temperature": 0, "num_predict": 20, "num_ctx": 2048, "num_thread": 2},
            })
            label = json.loads(result["response"])
            return label if label in choices else "UNCERTAIN"
        except (ModelError, OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError):
            return "UNCERTAIN"

    def analyze(self, path, ticket):
        prediction = analyze_file(path, None, ticket["videoId"], None, self.health, self.frames, self.generate)
        error = prediction["aiError"]
        if error:
            return "fail", {"ticket": ticket, "error": "MEDIA_INVALID" if error == "FRAMES_UNAVAILABLE" else error}
        return "complete", {
            "ticket": ticket, "modelVersion": self.name, "result": prediction["aiStatus"],
            "confidence": prediction["confidence"], "category": prediction["category"],
            "tags": prediction["tags"].split(", "),
        }
