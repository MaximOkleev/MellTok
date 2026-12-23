import logging
import sqlite3
import time
from pathlib import Path
from threading import Lock

import numpy as np
from encoder import sample

LOG = logging.getLogger("gunicorn.error")
EXTENSIONS = {".mp4", ".webm", ".mov", ".mkv", ".m4v", ".avi"}


def rank(rows, query):
    # A short scene can match even when most frames show something else.
    if not rows:
        return []
    scores = [(name, float(np.max(vectors @ query))) for name, vectors in rows]
    scores.sort(key=lambda hit: (-hit[1], hit[0]))
    best = scores[0][1]
    # CLIP scores are similarities, not probabilities. Suppress flat responses
    # (e.g. serial numbers) instead of forcing top-k results for every query.
    values = np.array([s for _, s in scores])
    cutoff = max(0.225, best - 0.025)
    if len(scores) >= 20:
        baseline, spread = values.mean(), max(0.008, values.std())
        if best < baseline + 2.7 * spread:
            return []
        cutoff = max(cutoff, baseline + 2 * spread)
    elif len(scores) >= 3:
        cutoff = max(cutoff, values.mean() + 0.012, best - 0.014)
    return [name for name, score in scores[:100] if score >= cutoff]


class Index:
    def __init__(self, encoder, folder=Path("/videos"), db="/index/clip-v1.sqlite"):
        self.encoder = encoder
        self.folder = folder
        self.db = db
        self.lock = Lock()
        self.rows = {}
        self.total = self.errors = 0

    def search(self, text):
        query = self.encoder.query(text)
        with self.lock:
            snapshot = list(self.rows.items())
        return rank(snapshot, query)

    def sync(self, conn):
        paths = {p.name: p for p in self.folder.iterdir() if p.suffix.lower() in EXTENSIONS
                 and not p.name.startswith(".") and not p.is_symlink() and p.is_file()}
        self.total = len(paths)
        self.errors = 0
        stamps = dict(conn.execute("select name, stamp from clips"))
        for name in stamps.keys() - paths.keys():
            with self.lock:
                self.rows.pop(name, None)
            with conn:
                conn.execute("delete from clips where name=?", (name,))
        for name, path in paths.items():
            try:
                info = path.stat()
                stamp = f"{info.st_size}:{info.st_mtime_ns}"
                if stamps.get(name) == stamp:
                    if name in self.rows:
                        continue
                    data = conn.execute("select vectors from clips where name=?", (name,)).fetchone()[0]
                    vectors = np.frombuffer(data, np.float32).reshape(-1, 512)
                else:
                    with self.lock:
                        self.rows.pop(name, None)
                    vectors = self.encoder.frames(sample(path))
                    if path.stat().st_mtime_ns != info.st_mtime_ns:
                        continue
                    with conn:
                        conn.execute("insert or replace into clips values (?, ?, ?)", (name, stamp, vectors.tobytes()))
                with self.lock:
                    self.rows[name] = vectors
            except Exception as exc:
                self.errors += 1
                LOG.warning("Clip indexing failed (%s), will retry", type(exc).__name__)

    def run(self):
        with sqlite3.connect(self.db) as conn:
            conn.execute("create table if not exists clips(name text primary key, stamp text, vectors blob)")
            while True:
                try:
                    self.sync(conn)
                except (OSError, sqlite3.Error) as exc:
                    LOG.warning("Index sync unavailable (%s)", type(exc).__name__)
                time.sleep(60)
