"""Decode one local clip without network, credentials, database or publication rights."""
import argparse
from pathlib import Path
import subprocess
import uuid


def check(path):
    if path.is_symlink() or not path.is_file() or path.suffix.lower() not in {
            ".mp4", ".m4v", ".mov", ".avi", ".mkv", ".webm"}:
        raise ValueError("Select one supported local video")
    name = "melltok-check-" + uuid.uuid4().hex
    try:
        result = subprocess.run([
            "docker", "run", "--rm", "--name", name, "--network", "none", "--read-only",
            "--user", "65534:65534", "--pids-limit", "64", "--cpus=1", "--memory=512m",
            "--cap-drop=ALL", "--security-opt=no-new-privileges",
            "--mount", f"source={path.resolve()},target=/input,readonly,type=bind",
            "--entrypoint", "ffmpeg", "melltok-telegram-importer",
            "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
            "-f", {".webm":"matroska", ".mkv":"matroska", ".avi":"avi"}.get(path.suffix.lower(),"mov"),
            "-threads", "2", "-i", "/input", "-map", "0:v:0", "-map", "0:a?",
            "-abort_on", "empty_output", "-f", "null", "-"],
            timeout=180, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except subprocess.TimeoutExpired:
        subprocess.run(["docker", "stop", "-t", "1", name], capture_output=True, timeout=15)
        return False
    return result.returncode == 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("clip", type=Path)
    if not check(parser.parse_args().clip):
        raise SystemExit("Check failed or timed out. Keep quarantined.")
    print("Decoded. Publication requires manual review.")
