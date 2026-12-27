"""Add scene boundaries to the uniform CLIP sample without changing topic classification."""
import av
import numpy as np
from PIL import ImageOps

from encoder import sample


def select(candidates, anchors, duration):
    # Non-maximum suppression in time avoids spending the budget on one transition.
    gap = min(3.0, max(0.4, duration / 30))
    budget = min(12, max(3, round(duration / 3)))
    chosen = []
    for score, at, image in sorted(candidates, key=lambda x: (-x[0], x[1])):
        if score < 0.075:
            break
        if all(abs(at - t) >= gap for t in anchors) and all(abs(at - t) >= gap for t, _ in chosen):
            chosen.append((at, image))
        if len(chosen) == budget:
            break
    return sorted(chosen, key=lambda x: x[0])


def changes(path, anchors):
    formats = {".webm": "matroska", ".mkv": "matroska", ".avi": "avi"}
    with av.open(str(path), options={"protocol_whitelist": "file"},
                 format=formats.get(path.suffix.lower(), "mov")) as container:
        stream = container.streams.video[0]
        stream.thread_count = 2
        duration = float(stream.duration * stream.time_base) if stream.duration else (container.duration or 0) / av.time_base
        if duration > 90:
            # Seek-free scan of keyframes bounds decoding on long compilations.
            stream.codec_context.skip_frame = 'NONKEY'
        step = max(0.32, duration / 120)
        candidates = []
        previous = None
        next_at = 0.0
        for number, frame in enumerate(container.decode(stream)):
            if number >= 7200 or len(candidates) >= 128:
                break
            if frame.pts is None:
                continue
            at = float((frame.pts - (stream.start_time or 0)) * stream.time_base)
            if at < next_at:
                continue
            next_at = at + step
            # Mean absolute RGB difference also detects a change in a static setting.
            small = frame.reformat(width=24, height=24, format="rgb24").to_ndarray().astype(np.float32)
            score = 0.14 if previous is None else float(np.abs(small - previous).mean() / 255)
            previous = small
            if score < 0.075:
                continue
            scale = min(1.0, 360 / max(frame.width, frame.height))
            image = frame.reformat(width=max(1, round(frame.width*scale)),
                                   height=max(1, round(frame.height*scale)), format="rgb24").to_image()
            candidates.append((score, at, image))
    return select(candidates, anchors, duration)


def encode(path, encoder):
    uniform = sample(path, timed=True)
    times = [at for at, _ in uniform]
    extra = changes(path, times)
    # Centre crops give detail, padded views retain the edges of portrait videos.
    images = [image for _, image in uniform + extra]
    full = [ImageOps.pad(image, (224, 224), color=(122, 116, 104)) for image in images]
    views = images + full
    vectors = np.concatenate([encoder.frames(views[i:i+8]) for i in range(0, len(views), 8)])
    ticks = np.asarray(times + [at for at, _ in extra], dtype=np.float32)
    return vectors[:len(uniform)], ticks, vectors
