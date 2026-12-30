"""Disposable upload-scanner tests: never reads the catalog or connects to a network."""
import argparse
from pathlib import Path
import subprocess

CODE = r'''
from pathlib import Path
import os, subprocess
from unittest.mock import patch
import upload_check as scanner

root = Path("/tmp")

def clip(name, size, duration, rate=8, crf=23):
    path = root / name
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                    f"testsrc2=size={size}:rate={rate}:duration={duration}",
                    "-an", "-c:v", "libx264", "-threads", "1", "-crf", str(crf), str(path)], check=True)
    os.chmod(path, 0o644)
    return path

original = clip("clean.mp4", "160x240", 2)
assert scanner.ready(), "AV readiness probe failed"
good = scanner.inspect(original)
assert good.startswith("CLEAN "), good
print("Real ClamAV and full decode:", good.split()[2:5], flush=True)

# Standard harmless antivirus test pattern, created only in the transient container.
test = root / "av-test.txt"
test.write_text("X5O!P%@AP[4" + chr(92) + "PZX54(P^)7CC)7}$" + "EICAR-STANDARD-" + "ANTIVIRUS-TEST-FILE!$H+H*", encoding="ascii")
os.chmod(test, 0o644)
assert scanner.scan(test) == "AV_BLOCKED", "Antivirus did not detect the standard test pattern"
test.unlink()
print("Real antivirus test signature blocked", flush=True)

with patch.object(scanner, "DATABASE", root / "missing"):
    assert scanner.scan(original) == "AV_UNAVAILABLE"
with patch.object(scanner, "scan", return_value="AV_BLOCKED"):
    assert scanner.inspect(original) == "AV_BLOCKED"
with patch.object(scanner, "scan", return_value="CLEAN"):
    duplicate = clip("duplicate.mp4", "160x240", 2, crf=35)
    result = scanner.inspect(duplicate)
    assert result.startswith("CLEAN "), result
    assert good.split()[1] != result.split()[1]
    first, second = good.split()[-1], result.split()[-1]
    matches = sum((int(first[i:i+16], 16) ^ int(second[i:i+16], 16)).bit_count() <= 8
                  and abs(int(first[i+16:i+18],16)-int(second[i+16:i+18],16)) <= 18
                  for i in range(0,90,18))
    assert matches >= 4, matches
    broken = root / "broken.mp4"
    broken.write_bytes(original.read_bytes()[:32])
    os.chmod(broken, 0o644)
    assert scanner.inspect(broken) == "INVALID_MEDIA"
    assert scanner.inspect(clip("wide.mp4", "4000x100", 1, rate=2)) == "RESOLUTION_LIMIT"
    assert scanner.inspect(clip("long.mp4", "32x32", 601, rate=1)) == "DURATION_LIMIT"
print("Missing DB, duplicate, malformed media, resolution and duration checks passed", flush=True)
'''

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", default="melltok-upload-check:verify")
    parser.add_argument("--av-database", type=Path, required=True)
    args = parser.parse_args()
    database = args.av_database.resolve(strict=True)
    if not database.is_dir():
        raise ValueError("Expected signatures directory")
    subprocess.run(["docker", "run", "--rm", "-i", "--network", "none", "--read-only",
                    "--memory", "2g", "--cpus", "1", "--pids-limit", "64", "--cap-drop", "ALL",
                    "--cap-add", "SETUID", "--cap-add", "SETGID", "--security-opt", "no-new-privileges",
                    "--tmpfs", "/tmp:size=128m,nosuid,nodev",
                    "--mount", f"type=bind,src={database},dst=/var/lib/clamav,readonly",
                    "--entrypoint", "python", args.image, "-B", "-"],
                   input=CODE.encode(), check=True, timeout=360)


if __name__ == "__main__":
    main()
