"""Offline batch worker. Raw OCR and transcript segments stay in the local index."""
import csv
import hashlib
import io
import json
from pathlib import Path
import runpy
import subprocess
import sys
import zipfile

import vosk

speech = runpy.run_path("/bench/speech-sample.py")


def captions(path):
    for at in (0, 3, 10, 25):
        image = subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-protocol_whitelist", "file",
                                "-ss", str(at), "-i", str(path), "-frames:v", "1", "-vf", "scale=720:-2",
                                "-f", "image2pipe", "-vcodec", "png", "-"], capture_output=True, timeout=20)
        if not image.stdout:
            break
        tsv = subprocess.run(["tesseract", "stdin", "stdout", "-l", "rus+eng", "--psm", "11", "tsv"],
                             input=image.stdout, capture_output=True, check=True, timeout=25).stdout
        words = [r["text"] for r in csv.DictReader(io.StringIO(tsv.decode()), delimiter="\t", quoting=csv.QUOTE_NONE)
                 if r["text"] and float(r["conf"]) >= 75]
        if words:
            yield dict(start=at, text=" ".join(words)[:500], source="frame")


def main():
    vosk.SetLogLevel(-1)
    archive = Path("/weights", speech["MODEL"] + ".zip")
    with archive.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != speech["DIGEST"]:
            raise ValueError("Invalid model")
    with zipfile.ZipFile(archive) as model:
        model.extractall("/tmp")
    model = vosk.Model("/tmp/" + speech["MODEL"])
    root = Path("/videos")
    dest = Path("/output/evidence.json")
    rows = json.loads(dest.read_text()) if dest.exists() else {}
    names = json.load(sys.stdin)
    failed = 0
    for i, name in enumerate(names, 1):
        path = root / name
        if path.parent != root or path.is_symlink() or not path.is_file():
            failed += 1
            continue
        stat = path.stat()
        stamp = f"{stat.st_size}:{stat.st_mtime_ns}"
        if rows.get(name, {}).get("stamp") == stamp:
            continue
        try:
            audio = speech["audio"](path)
            segments = speech["decode"](vosk.KaldiRecognizer(model, 16000), audio) if audio else []
            parts = [dict(s, source="speech") for s in segments] + list(captions(path))
            rows[name] = dict(stamp=stamp, parts=parts)
            speech["save"](str(dest), rows)
        except (ValueError, OSError, subprocess.SubprocessError):
            failed += 1
        if i % 10 == 0:
            print("Processed", i, flush=True)
    print("Total", len(names), "failed", failed, "with evidence", sum(bool(r["parts"]) for r in rows.values()))
    return int(bool(failed))


if __name__ == "__main__":
    sys.exit(main())
