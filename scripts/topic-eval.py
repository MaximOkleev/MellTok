"""Visual genre and secondary scene checks on the two frozen MellTok catalogs."""
from collections import Counter
import hashlib
import json
from pathlib import Path
import random
import sqlite3

from encoder import Encoder
from indexer import Index
from topics import Topics

# Positive scene labels refer to the search benchmark's catalog IDs.
# A comedy clip can contain a sports or transport scene without changing genre.
SCENES = {
    "Животные": [12, 94, 95, 155, 163],
    "Транспорт": [54, 83, 108, 196, 77],
    "Спорт": [42],
    "Игры": [19],
    "Еда": [88, 110, 250],
    "Быт": [133, 117, 212],
    "Места": [167, 241, 60, 62, 181],
    "Люди": [56, 115, 104],
}
old = {v["id"]: v["name"] for v in json.loads(Path("/work/catalog.json").read_text())}
topics = Topics(Encoder())

with sqlite3.connect("file:/work/clip-v2.sqlite?mode=ro", uri=True) as db:
    topics.calibrate([Index._cached(db, name)[0] for name in old.values()])
    results = [topics.classify(Index._cached(db, name)[0]) for name in old.values()]
    print("Scene labels per clip:", round(sum(len(row["sceneTags"]) for row in results) / len(results), 2))
    for label, ids in SCENES.items():
        matches = 0
        for number in ids:
            result = topics.classify(Index._cached(db, old[number])[0])
            matches += label.lower() in result["tags"].split(", ")
        print(label, "scene tags", matches, "/", len(ids))

with sqlite3.connect("file:/new/clip-v2.sqlite?mode=ro", uri=True) as db:
    candidates = sorted({r[0] for r in db.execute("SELECT name FROM clips") if r[0].startswith("tg_")} - set(old.values()))
    if len(candidates) != 95:
        raise SystemExit("Use the annotated 344-video snapshot")
    sample = random.Random(1515).sample(candidates, 30)
    if hashlib.sha256("\n".join(sample).encode()).hexdigest() != "bfecd2e71ba30d3d961c1fa1bc49b295b049b80bbecdc61b41b466ad6427c26d":
        raise SystemExit("Preview sample changed. Review labels first.")
    # All 30 preview images in this additional batch show meme edits.
    counts = Counter(topics.classify(Index._cached(db, name)[0])["category"] for name in sample)
    print("New meme previews, CLIP only:", dict(counts))
