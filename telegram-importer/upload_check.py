"""Networkless inspection of manual uploads and Telegram imports. No catalog mount or model access."""
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import time
import sys
import tempfile

INBOX = Path("/incoming")
RESULTS = Path("/verdicts")
MAX_SECONDS = 600
DATABASE = Path("/var/lib/clamav")


def scan(path):
    try:
        # Never interpret a missing, outdated or unreadable database as a clean scan.
        if not all(any((DATABASE / (name + "." + suffix)).is_file() for suffix in ("cvd", "cld"))
                   for name in ("main", "daily")):
            return "AV_UNAVAILABLE"
        # The probe and the worker share the same 2 GiB limit in the Linux container.
        import fcntl
        with open("/tmp/melltok-clam.lock", "a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            result = subprocess.run([
                "clamscan", "--no-summary", "--fail-if-cvd-older-than=7", "--alert-exceeds-max=yes",
                "--max-filesize=500M", "--max-scansize=1000M", str(path)
            ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=100,
                user=65534, group=65534, extra_groups=[])
        return {0: "CLEAN", 1: "AV_BLOCKED"}.get(result.returncode, "AV_UNAVAILABLE")
    except (OSError, subprocess.TimeoutExpired):
        return "AV_UNAVAILABLE"


def ready():
    with tempfile.NamedTemporaryFile() as probe:
        probe.write(b"MellTok synthetic AV readiness probe")
        probe.flush()
        path = Path(probe.name)
        path.chmod(0o644)
        return scan(path) == "CLEAN"


def media(command, timeout):
    return subprocess.check_output(command, timeout=timeout, stderr=subprocess.DEVNULL,
                                   user=65534, group=65534, extra_groups=[])


def fingerprint(path, source, duration):
    # Five 64-bit horizontal difference hashes and mean luminance values.
    frames = []
    for fraction in (0.1, 0.3, 0.5, 0.7, 0.9):
        pixels = media(["ffmpeg", "-nostdin", "-v", "error", "-ss", str(max(0, duration*fraction - 0.1)),
                        *source, "-map", "0:v:0", "-frames:v", "1", "-vf", "scale=9:8:flags=area",
                        "-threads", "1", "-pix_fmt", "gray", "-f", "rawvideo", "pipe:1"], 6)
        if len(pixels) != 72:
            raise ValueError()
        bits = sum((pixels[i] > pixels[i + 1]) << (i - i // 9) for i in range(72) if i % 9 != 8)
        frames.append(f"{bits:016x}{sum(pixels)//72:02x}")
    return "".join(frames)


def inspect(path):
    verdict = scan(path)
    if verdict != "CLEAN":
        return verdict
    fmt = {".webm": "matroska", ".mkv": "matroska", ".avi": "avi"}.get(path.suffix, "mov")
    source = ["-protocol_whitelist", "file", "-f", fmt, "-threads", "2", "-i", str(path)]
    try:
        info = json.loads(media(["ffprobe", "-v", "error", "-show_entries",
                                 "format=duration:stream=codec_type,width,height,duration:stream_disposition=attached_pic",
                                 "-of", "json", *source], 10))
        streams = info["streams"]
        video = [s for s in streams if s["codec_type"] == "video"]
        if len(video) != 1 or video[0]["disposition"]["attached_pic"]:
            return "INVALID_MEDIA"
        width, height = video[0]["width"], video[0]["height"]
        if min(width, height) <= 0 or min(width, height) > 2160 or max(width, height) > 3840:
            return "RESOLUTION_LIMIT"
        duration = float(info["format"]["duration"])
        if not 0 < duration <= MAX_SECONDS or any(
                float(s.get("duration", 0)) > MAX_SECONDS for s in streams):
            return "DURATION_LIMIT"
        progress = media(["ffmpeg", "-nostdin", "-v", "error", "-xerror", *source,
                          "-map", "0:v:0", "-map", "0:a?", "-progress", "pipe:1",
                          "-abort_on", "empty_output+empty_output_stream", "-f", "null", "-"], 160)
        times = re.findall(rb"^out_time_us=(\d+)$", progress, re.M)
        if not times or int(times[-1]) > MAX_SECONDS * 1_000_000:
            return "DURATION_LIMIT"
        signature = fingerprint(path, source, duration)
        with path.open("rb") as stream:
            checksum = hashlib.file_digest(stream, "sha256").hexdigest()
        return f"CLEAN {checksum} {width} {height} {math.ceil(duration)} {signature}"
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, OverflowError):
        return "INVALID_MEDIA"


def imported_images(path, seconds):
    fmt = {".webm": "matroska", ".mkv": "matroska", ".avi": "avi"}.get(path.suffix, "mov")
    source = ["-protocol_whitelist", "file", "-f", fmt, "-threads", "2", "-i", str(path)]
    frames = (
        (".preview.jpg", ["-ss", "0", *source, "-map", "0:v:0",
                          "-vf", "scale=960:960:force_original_aspect_ratio=decrease"]),
        (".thumbs.jpg", [*source, "-map", "0:v:0",
                         "-vf", f"fps=10/{max(1, seconds)},scale=160:90:force_original_aspect_ratio=increase,crop=160:90,tile=10x1"]),
    )
    for suffix, args in frames:
        jpeg = media(["ffmpeg", "-nostdin", "-v", "error", *args, "-frames:v", "1",
                      "-threads", "1", "-q:v", "4", "-c:v", "mjpeg", "-f", "image2pipe", "pipe:1"], 30)
        if not 4 <= len(jpeg) <= 2 * 1024 * 1024 or not jpeg.startswith(b"\xff\xd8") or not jpeg.endswith(b"\xff\xd9"):
            raise ValueError("Invalid generated preview")
        result = RESULTS / (path.name + suffix)
        temp = RESULTS / (path.name + suffix + ".part")
        temp.write_bytes(jpeg)
        temp.replace(result)


def poll():
    for path in INBOX.iterdir():
        if not re.fullmatch(r"(upload|import)_[a-f0-9-]{36}\.(mp4|mov|webm|mkv|avi|m4v)", path.name):
            continue
        result = RESULTS / path.name
        if result.exists() or path.is_symlink() or not path.is_file():
            continue
        verdict = inspect(path)
        if path.name.startswith("import_") and verdict.startswith("CLEAN "):
            try:
                imported_images(path, int(verdict.split()[4]))
            except (OSError, ValueError, subprocess.SubprocessError):
                verdict = "INVALID_MEDIA"
                for suffix in (".preview.jpg", ".thumbs.jpg", ".preview.jpg.part", ".thumbs.jpg.part"):
                    (RESULTS / (path.name + suffix)).unlink(missing_ok=True)
        if path.is_file():
            temp = RESULTS / ".verdict"
            temp.write_text(verdict, encoding="ascii")
            temp.replace(result)
    for result in RESULTS.iterdir():
        match = re.fullmatch(r"((upload|import)_[a-f0-9-]{36}\.(mp4|mov|webm|mkv|avi|m4v))(?:\.(?:preview|thumbs)\.jpg(?:\.part)?)?", result.name)
        if match and not (INBOX / match.group(1)).exists():
            result.unlink(missing_ok=True)


if __name__ == "__main__":
    if sys.argv[1:] == ["--health"]:
        sys.exit(0 if ready() else 1)
    while True:
        poll()
        time.sleep(0.2)
