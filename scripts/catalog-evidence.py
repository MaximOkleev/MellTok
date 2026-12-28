"""Collect an offline review set, without changing PostgreSQL or the running search service."""
import argparse
import json
import os
import runpy
import subprocess
from pathlib import Path

labels = runpy.run_path(str(Path(__file__).with_name("label-catalog.py")))
root = labels["ROOT"]
out = root / "build/evidence"
if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--review", action="store_true", help="Generate local category proposals")
    parser.add_argument("--publish", action="store_true", help="Replace the search text index after extraction")
    args = parser.parse_args()
    out.mkdir(parents=True, exist_ok=True)
    if out.resolve() != out.absolute():
        raise ValueError("Use a local output directory")
    if os.name == "nt":
        from recovery import private
        private(out)
    rows = labels["postgres"]("SELECT to_jsonb(v.stored_file_name) FROM videos v WHERE " +
                              labels["IDLE"] + ("" if args.all else " AND " + labels["UNKNOWN"]) + " ORDER BY v.id", 1)
    if not rows:
        raise SystemExit("No eligible videos")
    subprocess.run(["docker", "run", "--rm", "-i", "--network", "none", "--cpus=2", "--memory=2g",
                    "-v", f"{root / 'storage/videos'}:/videos:ro", "-v", f"{root / 'scripts'}:/bench:ro",
                    "-v", f"{root / 'build/speech13'}:/weights:ro", "-v", f"{out}:/output",
                    "melltok-evidence:17"], input=json.dumps(rows).encode(), check=True)
    if args.review:
        (out / "selection.json").write_text(json.dumps(rows), encoding="utf8")
        subprocess.run(["docker", "run", "--rm", "--network", "none", "--cpus=2",
                        "-v", f"{root / 'storage/videos'}:/videos:ro", "-v", f"{root / 'scripts'}:/bench:ro",
                        "-v", f"{root / 'storage/search-index'}:/new:ro", "-v", f"{out}:/output",
                        "-v", f"{root / 'video-search'}:/app:ro",
                        "-v", f"{root / 'storage/search-models'}:/models:ro", "-e", "PYTHONPATH=/app",
                        "melltok-video-search", "python", "-B", "/bench/review-evidence.py"], check=True)
    if args.publish:
        target = root / "storage/search-index/evidence.json"
        data = json.loads((out / "evidence.json").read_text(encoding="utf8"))
        allowed = set(labels["postgres"]("SELECT to_jsonb(v.stored_file_name) FROM videos v WHERE " +
                                         labels["IDLE"], 1))
        temp = target.with_suffix(".tmp")
        with temp.open("x", encoding="utf8") as stream:
            json.dump({name: row for name, row in data.items() if name in allowed}, stream, ensure_ascii=False)
        temp.replace(target)
