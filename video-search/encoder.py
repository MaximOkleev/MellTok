"""Multilingual CLIP. Both towers project into the same normalized 512-D space."""
from pathlib import Path
from io import BytesIO
from functools import lru_cache

import av
import numpy as np
import onnxruntime as ort
from PIL import Image, ImageOps
from safetensors.numpy import load_file
from tokenizers import Tokenizer


def session(path, threads):
    settings = ort.SessionOptions()
    settings.intra_op_num_threads = threads
    settings.add_session_config_entry("session.intra_op.allow_spinning", "0")
    return ort.InferenceSession(str(path), settings, providers=["CPUExecutionProvider"])


def unit(x):
    return x / np.maximum(np.linalg.norm(x, axis=-1, keepdims=True), 1e-8)


class Encoder:
    def __init__(self, models=Path("/models"), *, with_vision=True):
        self.text = session(models / "text.onnx", 2)
        self.tokenizer = Tokenizer.from_file(str(models / "tokenizer.json"))
        self.tokenizer.enable_truncation(max_length=128)
        self.projection = load_file(str(models / "dense.safetensors"))["linear.weight"]
        self.vision = session(models / "vision.onnx", 4) if with_vision else None

    @lru_cache(maxsize=128)
    def query(self, text):
        tokens = self.tokenizer.encode(text)
        inputs = {"input_ids": tokens.ids, "attention_mask": tokens.attention_mask,
                  "token_type_ids": tokens.type_ids}
        feed = {item.name: np.array([inputs[item.name]], dtype=np.int64) for item in self.text.get_inputs()}
        hidden = self.text.run(None, feed)[0][0]
        return unit(hidden.mean(axis=0) @ self.projection.T)

    def frames(self, images):
        if self.vision is None:
            raise ValueError("Text-only encoder cannot index frames")
        pixels = np.stack([np.asarray(ImageOps.fit(image.convert("RGB"), (224, 224),
                                 method=Image.Resampling.BICUBIC)) for image in images]).astype(np.float32) / 255
        pixels -= np.array([0.48145466, 0.4578275, 0.40821073], dtype=np.float32)
        pixels /= np.array([0.26862954, 0.26130258, 0.27577711], dtype=np.float32)
        output = self.vision.run(["image_embeds"], {"pixel_values": pixels.transpose(0, 3, 1, 2)})[0]
        return unit(output)


def sample(path, *, timed=False):
    # Seek to keyframes and decode only until the desired timestamp.
    formats = {".webm": "matroska", ".mkv": "matroska", ".avi": "avi"}
    with av.open(str(path), options={"protocol_whitelist": "file"},
                 format=formats.get(path.suffix.lower(), "mov")) as container:
        stream = container.streams.video[0]
        stream.thread_count = 2
        seconds = float(stream.duration * stream.time_base) if stream.duration else (container.duration or 0) / av.time_base
        count = min(8, max(3, round(seconds / 4)))
        frames = []
        for i in range(count if seconds else 1):
            target = int((i + 0.5) * seconds / count / stream.time_base) + (stream.start_time or 0)
            if seconds:
                container.seek(target, stream=stream)
            for frame in container.decode(stream):
                if frame.pts is None or frame.pts >= target:
                    image = frame.to_image()
                    pts = frame.pts if frame.pts is not None else target
                    at = max(0.0, float((pts - (stream.start_time or 0)) * stream.time_base))
                    frames.append((at, image) if timed else image)
                    break
        if not frames:
            raise ValueError("No frames")
        return frames


def montage(frames):
    """Keep the original aspect ratio and use the exact CLIP sampling positions."""
    sheet = Image.new("RGB", (480, 480))
    for i, frame in enumerate((frames[0], frames[len(frames) // 2], frames[-1])):
        sheet.paste(ImageOps.pad(frame, (160, 320)), (i * 160, 80))
    output = BytesIO()
    sheet.save(output, "JPEG", quality=91)
    return output.getvalue()
