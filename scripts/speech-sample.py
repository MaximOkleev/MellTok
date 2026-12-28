"""Reproduce the offline Russian speech pilot. No live application settings are changed.

Run with Python 3.11+: python scripts/speech-sample.py --prepare
Omit --prepare to reuse cached weights and Docker image without network access.
Use --wav to save local reference audio for a separate, blinded listening check.
"""
import argparse
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import random
import subprocess
import sys
import time
import urllib.request
import wave
import zipfile

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "build/speech13"
MODEL = "vosk-model-small-ru-0.22"
DIGEST = "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
IMAGE = "melltok-asr:vosk-0.3.45"


def prepare(folder):
    # Docker reads only the Dockerfile and public package dependencies.
    subprocess.run(["docker", "build", "--pull=false", "-t", IMAGE, "-"],
                   input=Path(__file__).with_name("speech.Dockerfile").read_bytes(), check=True)
    target = folder / (MODEL + ".zip")
    if not target.is_file():
        with urllib.request.urlopen("https://alphacephei.com/vosk/models/" + target.name, timeout=120) as stream:
            data = stream.read(48 * 1024**2)
        if hashlib.sha256(data).hexdigest() != DIGEST:
            raise ValueError("Unexpected Vosk download")
        target.write_bytes(data)


def host():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", action="store_true")
    parser.add_argument("--wav", action="store_true")
    parser.add_argument("--ids", nargs="+", type=int, help="Fixed list of eligible video IDs")
    args = parser.parse_args()
    WORK.mkdir(mode=0o700, parents=True, exist_ok=True)
    if WORK.resolve() != WORK.absolute():
        raise ValueError("Use a local output directory")
    if os.name == "nt":
        from recovery import private
        private(WORK)
    if args.prepare:
        prepare(WORK)
    if not (WORK / (MODEL + ".zip")).is_file():
        raise ValueError("Run --prepare first")
    sql = """COPY (SELECT id,stored_file_name,duration_sec FROM videos
             WHERE status='ACTIVE' AND processing_status='READY'
             AND duration_sec BETWEEN 8 AND 45 ORDER BY id) TO STDOUT WITH (FORMAT CSV);"""
    catalog = subprocess.check_output([
        "docker", "compose", "exec", "-T", "postgres", "sh", "-c",
        'exec psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'
    ], input=sql.encode(), cwd=ROOT)
    rows = list(csv.reader(io.StringIO(catalog.decode("utf8"))))
    if args.ids:
        available = {int(r[0]): r for r in rows}
        if len(set(args.ids)) != len(args.ids) or len(args.ids) > 20:
            raise ValueError("Expected up to 20 distinct IDs")
        rows = [available[i] for i in args.ids]
    else:
        random.Random(13).shuffle(rows)
    subprocess.run([
        "docker", "run", "--rm", "-i", "--network", "none", "--cpus=2", "--memory=2g",
        "--mount", f"type=bind,source={ROOT / 'storage/videos'},target=/videos,readonly",
        "--mount", f"type=bind,source={Path(__file__).resolve()},target=/bench.py,readonly",
        "--mount", f"type=bind,source={WORK},target=/work",
        IMAGE, "--worker"
    ], input=json.dumps({"rows": rows, "wav": args.wav, "fixed": bool(args.ids)}).encode(), check=True)


def audio(path):
    process = subprocess.run([
        "ffmpeg", "-nostdin", "-v", "error", "-protocol_whitelist", "file",
        "-i", str(path), "-map", "0:a:0", "-vn", "-t", "45", "-ac", "1",
        "-af", "aresample=16000:async=1:first_pts=0", "-ar", "16000", "-f", "s16le", "-"
    ], capture_output=True, timeout=30)
    return process.stdout if process.returncode == 0 else b""


def decode(recognizer, data):
    recognizer.SetWords(True)
    groups = []
    for pos in range(0, len(data), 8000):
        if recognizer.AcceptWaveform(data[pos:pos + 8000]):
            groups.append(json.loads(recognizer.Result()).get("result", []))
    groups.append(json.loads(recognizer.FinalResult()).get("result", []))
    segments = []
    previous = 0.0
    for words in groups:
        # Bound the time between the returned seek target and each matching word.
        current = None
        for word in words:
            if not (previous <= word["start"] < word["end"] <= len(data) / 32000 and word["word"].strip()):
                raise ValueError("Invalid speech timestamp or empty word")
            previous = word["end"]
            if (current is None or word["start"] - current["end"] >= 0.6
                    or word["end"] - current["start"] > 3.0):
                current = dict(start=word["start"], end=word["end"], text=word["word"], starts=[word["start"]])
                segments.append(current)
            else:
                current.update(end=word["end"], text=current["text"] + " " + word["word"])
                current["starts"].append(word["start"])
    return segments


def save(name, value):
    target = Path(name)
    temp = target.with_suffix(".tmp")
    temp.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    temp.replace(target)


def worker():
    import vosk
    vosk.SetLogLevel(-1)
    options = json.load(sys.stdin)
    archive = Path(MODEL + ".zip")
    with archive.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != DIGEST:
            raise ValueError("Vosk model checksum mismatch")
    with zipfile.ZipFile(archive) as model:
        model.extractall("/tmp")
    source = Path("/videos")
    rows = []
    if options["wav"]:
        Path("wav").mkdir(mode=0o700, exist_ok=True)
    begin = time.monotonic()
    for ident, name, _ in options["rows"]:
        path = source / name
        if not ident.isdigit() or path.parent != source or path.is_symlink() or not path.is_file():
            raise ValueError("Unsafe or missing media")
        data = audio(path)
        if not data:
            if options["fixed"]:
                raise ValueError(f"No audio decoded for video {ident}")
            continue
        rows.append((int(ident), name, data))
        if options["wav"]:
            with wave.open(f"wav/{ident}.wav", "wb") as out:
                out.setparams((1, 2, 16000, 0, "NONE", "NONE"))
                out.writeframes(data)
        if len(rows) == 20:
            break
    if not rows:
        raise ValueError("No audio to evaluate")
    extracted = time.monotonic()
    print("Selected IDs", [i for i, _, _ in rows], flush=True)
    recognizer_model = vosk.Model("/tmp/" + MODEL)
    loaded = time.monotonic()
    results = {}
    measures = []
    for ident, name, data in rows:
        start = time.monotonic()
        segments = decode(vosk.KaldiRecognizer(recognizer_model, 16000), data)
        measures.append(dict(id=ident, audio_sec=len(data) / 32000, segments=len(segments),
                             words=sum(len(s["text"].split()) for s in segments),
                             asr_sec=round(time.monotonic() - start, 3)))
        results[name] = segments
    summary = dict(model=MODEL, sample_size=len(rows), seed=None if options["fixed"] else 13,
                   with_text=sum(bool(s) for s in results.values()),
                   audio_sec=round(sum(r["audio_sec"] for r in measures), 3),
                   extract_sec=round(extracted - begin, 3), model_load_sec=round(loaded - extracted, 3),
                   asr_sec=round(time.monotonic() - loaded, 3))
    save("segments.json", results)
    save("measurements.json", {**summary, "clips": measures})
    print(summary, flush=True)


if __name__ == "__main__":
    if sys.argv[1:] == ["--worker"] and Path(__file__).resolve() == Path("/bench.py"):
        worker()
    else:
        host()
