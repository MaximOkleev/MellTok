import base64
import logging
import sqlite3
import time
from pathlib import Path
from threading import Lock

import numpy as np
from encoder import montage, sample
from scenes import encode
from topics import Topics
from evidence import load_evidence, merge_hits, build_postings, candidates

LOG = logging.getLogger("gunicorn.error")
EXTENSIONS = {".mp4", ".webm", ".mov", ".mkv", ".m4v", ".avi"}


def rank(timelines, query, *, include_moments=False, calibrated=False, minimum=0.14):
    hits = []
    for name, (vectors, ticks) in timelines:
        values = vectors @ query
        best = int(values.argmax())
        # Padded views follow all the crops in exactly the same order.
        hits.append((name, float(values[best]), float(ticks[best % len(ticks)])))
    if not hits:
        return []
    hits.sort(key=lambda hit: (-hit[1], hit[0]))
    best = hits[0][1]
    cutoff = max(0.104 if calibrated else minimum, best - 0.025)
    values = np.array([s for _, s, _ in hits])
    if len(hits) >= 20:
        baseline, spread = values.mean(), max(0.008, values.std())
        z = (best - baseline) / spread
        # In a short list the maximum attainable standardized score is smaller.
        if z < (3.0 if calibrated else 2.7 if len(hits) >= 100 else 2.4):
            return []
        cutoff = max(cutoff, baseline + 2 * spread)
    elif len(hits) >= 3:
        cutoff = max(cutoff, values.mean() + 0.012, best - 0.014)
    return [dict(name=name, atSec=round(at, 3), source="frame") if include_moments else name
            for name, score, at in hits[:100] if score >= cutoff]


class Index:
    def __init__(self, encoder, folder=Path("/videos"), db="/index/clip-v2.sqlite"):
        self.encoder = encoder
        self.folder = folder
        self.db = db
        self.lock = Lock()
        self.rows = {}  # Original uniform crops only, for the topic classifier.
        self.timelines = {}
        self.stamps = {}
        self.evidence = {}
        self.postings = None
        self.sync_ms = None
        self.last_sync = None
        self.topics = Topics(encoder)
        self.total = self.errors = 0

    def search(self, text, *, include_moments=False, strict=False):
        # Discount visual features common to many unrelated topic descriptions.
        quoted = len(text) > 2 and (text[0], text[-1]) in (('"', '"'), ('«', '»'))
        with self.lock:
            snapshot = [] if quoted else list(self.timelines.items())
            evidence = candidates(text, self.evidence, self.postings)
        if quoted:
            hits = merge_hits(text[1:-1], evidence, [])
            return hits if include_moments else [row["name"] for row in hits]
        # The stricter policy was calibrated on 250 clips. For small catalogs
        # keep the original score scale and demand a stronger absolute match.
        calibrated = strict and len(snapshot) >= 100
        query = self.encoder.query(text) - (0.8 if calibrated else 0.6) * self.topics.queries.mean(axis=0)
        visual = rank(snapshot, query, include_moments=True, calibrated=calibrated,
                      minimum=0.16 if strict and not calibrated else 0.14)
        hits = merge_hits(text, evidence, visual)
        return hits if include_moments else [row["name"] for row in hits]

    def classify(self, name, *, fresh=False, include_frames=False):
        if (not name or name.startswith(".") or Path(name).name != name or "\\" in name
                or Path(name).suffix.lower() not in EXTENSIONS):
            return None
        with self.lock:
            frames, stamp = self.rows.get(name), self.stamps.get(name)
        path = self.folder / name
        try:
            if path.is_symlink() or not path.is_file():
                return None
            info = path.stat()
            images = None
            if frames is None or stamp != f"{info.st_size}:{info.st_mtime_ns}":
                if not fresh:
                    return None
                # A new import can arrive before sync. Only the worker persists vectors.
                images = sample(path)
                frames = self.encoder.frames(images)
            parts = self.evidence.get(name, ()) if stamp == f"{info.st_size}:{info.st_mtime_ns}" else ()
            result = self.topics.classify(frames, parts)
            # Only the authenticated importer needs pixels, and only on the slow path.
            if include_frames and (result["category"] == "Другое" or result["margin"] < 0.035):
                result["montage"] = base64.b64encode(montage(images or sample(path))).decode("ascii")
            if info.st_mtime_ns != path.stat().st_mtime_ns:
                return None
            return result
        except (OSError, ValueError):
            return None

    def _forget(self, name):
        with self.lock:
            self.rows.pop(name, None)
            self.timelines.pop(name, None)
            self.stamps.pop(name, None)
            self.evidence.pop(name, None)

    @staticmethod
    def _cached(conn, name):
        data, times, count = conn.execute(
            "select vectors, ticks, uniform from clips where name=?", (name,)
        ).fetchone()
        try:
            vectors = np.frombuffer(data, np.float32).reshape(-1, 512)
            ticks = np.frombuffer(times, np.float32)
            if (1 <= count <= len(ticks) <= 20 and len(vectors) == 2 * len(ticks)
                    and np.isfinite(vectors).all() and np.isfinite(ticks).all() and (ticks >= 0).all()):
                return vectors[:count], ticks, vectors
        except (TypeError, ValueError):
            pass
        return None  # Recompute only the damaged record.

    def sync(self, conn):
        started = time.monotonic()
        conn.execute("""create table if not exists clips(
            name text primary key, stamp text not null, vectors blob not null,
            ticks blob not null, uniform integer not null)""")
        paths = {p.name: p for p in self.folder.iterdir() if p.suffix.lower() in EXTENSIONS
                 and not p.name.startswith(".") and not p.is_symlink() and p.is_file()}
        self.total = len(paths)
        self.errors = 0
        stamps = dict(conn.execute("select name, stamp from clips"))
        for name in (stamps.keys() | self.stamps.keys()) - paths.keys():
            self._forget(name)
            with conn:
                conn.execute("delete from clips where name=?", (name,))
        for name, path in paths.items():
            try:
                info = path.stat()
                stamp = f"{info.st_size}:{info.st_mtime_ns}"
                if self.stamps.get(name) == stamp == stamps.get(name):
                    continue
                self._forget(name)
                cached = self._cached(conn, name) if stamps.get(name) == stamp else None
                uniform, ticks, vectors = cached or encode(path, self.encoder)
                after = path.stat()
                if path.is_symlink() or (info.st_size, info.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    continue
                if cached is None:
                    with conn:
                        conn.execute("insert or replace into clips values (?, ?, ?, ?, ?)",
                                     (name, stamp, vectors.tobytes(), ticks.tobytes(), len(uniform)))
                with self.lock:
                    self.rows[name] = uniform
                    self.timelines[name] = (vectors, ticks)
                    self.stamps[name] = stamp
            except Exception as exc:
                self._forget(name)
                self.errors += 1
                LOG.warning("Clip indexing failed (%s), will retry", type(exc).__name__)
        self.topics.calibrate(list(self.rows.values()))
        evidence = load_evidence(Path(self.db).parent, self.stamps)
        postings = build_postings(evidence)
        with self.lock:
            self.evidence = evidence
            self.postings = postings
            self.sync_ms = round((time.monotonic() - started) * 1000)
            self.last_sync = time.time()

    def run(self):
        with sqlite3.connect(self.db) as conn:
            while True:
                try:
                    self.sync(conn)
                except (OSError, sqlite3.Error) as exc:
                    LOG.warning("Index sync unavailable (%s)", type(exc).__name__)
                time.sleep(60)
