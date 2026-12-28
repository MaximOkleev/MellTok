"""Dry run on an isolated snapshot. Never changes the catalog."""
import hashlib
import json
from pathlib import Path
import sqlite3

from encoder import Encoder
from evidence import load_evidence
from indexer import Index
from topics import Topics

root = Path("/output")
topics = Topics(Encoder())
candidates = []
review = []
details = 0
with sqlite3.connect("file:/new/clip-v2.sqlite?mode=ro", uri=True) as db:
    stamps = dict(db.execute("select name, stamp from clips"))
    topics.calibrate([Index._cached(db, name)[0] for name in stamps])
    evidence = load_evidence(root, stamps)
    selected = set(json.loads((root / "selection.json").read_text()))
    for name, parts in evidence.items():
        if name not in selected:
            continue
        path = Path("/videos") / name
        if path.parent != Path("/videos") or path.is_symlink() or not path.is_file():
            continue
        info = path.stat()
        if stamps[name] != f"{info.st_size}:{info.st_mtime_ns}":
            continue
        result = topics.classify(Index._cached(db, name)[0], parts)
        details += bool(result["sceneTags"])
        review.append(dict(storedFileName=name, category=result["category"],
                           tagSources=result["tagSources"], reviewNeeded=result["reviewNeeded"],
                           margin=result["margin"], agreement=result["agreement"]))
        if result["category"] == "Другое" or result["margin"] < 0.035:
            continue
        with path.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        candidates.append(dict(storedFileName=name, fileHash=digest, category=result["category"],
                               tags=result["tags"], confidence=result["confidence"]))
review.sort(key=lambda row: (not row["reviewNeeded"], row["margin"]))
(root / "review.json").write_text(json.dumps(review, ensure_ascii=False, indent=2), encoding="utf8")
(root / "proposals.json").write_text(json.dumps(candidates, ensure_ascii=False, indent=2), encoding="utf8")
print("Matched", len(evidence.keys() & selected), "with scene tags", details, "strong candidates", len(candidates))
