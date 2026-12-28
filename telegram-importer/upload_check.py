"""Offline decoder for the optional upload quarantine. No network or catalog mount."""
from pathlib import Path
import re
import subprocess
import time

INBOX = Path("/incoming")
RESULTS = Path("/verdicts")


def decode(path):
    fmt = {".webm": "matroska", ".mkv": "matroska", ".avi": "avi"}.get(path.suffix, "mov")
    try:
        job = subprocess.run([
            "ffmpeg", "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
            "-f", fmt, "-threads", "2", "-i", str(path), "-map", "0:v:0", "-map", "0:a?",
            "-abort_on", "empty_output+empty_output_stream", "-f", "null", "-"
        ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=160,
            user=65534, group=65534, extra_groups=[])
        return job.returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def poll():
    for path in INBOX.iterdir():
        if not re.fullmatch(r"upload_[a-f0-9-]{36}\.(mp4|mov|webm|mkv|avi|m4v)", path.name):
            continue
        result = RESULTS / path.name
        if result.exists() or path.is_symlink() or not path.is_file():
            continue
        verdict = "ok" if decode(path) else "reject"
        if path.is_file():
            temp = RESULTS / ".verdict"
            temp.write_text(verdict, encoding="ascii")
            temp.replace(result)
    for result in RESULTS.glob("upload_*"):
        if not (INBOX / result.name).exists():
            result.unlink(missing_ok=True)


if __name__ == "__main__":
    while True:
        poll()
        time.sleep(0.2)
