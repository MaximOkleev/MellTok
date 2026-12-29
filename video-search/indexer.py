import base64
from contextlib import closing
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
from index_format import prepare_index, validate_index, identity, fingerprint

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
    def __init__(self, encoder, folder=Path("/videos"), db="/index/clip-v3.sqlite", *, enable_evidence=True, allow_reindex=True):
        self.encoder = encoder
        self.folder = folder
        self.db = db
        self.lock = Lock()
        self.rows = {}  # Original uniform crops only, for the topic classifier.
        self.timelines = {}
        self.stamps = {}
        self.identities = {}
        self.hashes = {}
        self.next_verify = {}
        self.enable_evidence = enable_evidence
        self.allow_reindex = allow_reindex
        self.evidence = {}
        self.postings = None
        self.sync_ms = None
        self.last_sync = None
        self.topics = Topics(encoder)
        self.total = self.errors = 0

    def search(self, text, *, include_moments=False, strict=False):
        return self._search(text, include_moments, strict, False)[0]

    def checked_search(self, text, *, include_moments=False, strict=False):
        return self._search(text, include_moments, strict, True)

    def _search(self, text, include_moments, strict, validate_media):
        # Discount visual features common to many unrelated topic descriptions.
        quoted = len(text) > 2 and (text[0], text[-1]) in (('"', '"'), ('«', '»'))
        with self.lock:
            snapshot = [] if quoted else list(self.timelines.items())
            evidence = candidates(text, self.evidence, self.postings)
            identities = dict(self.identities) if validate_media else {}
            hashes = dict(self.hashes) if validate_media else {}
        if quoted or not snapshot:
            hits = merge_hits(text[1:-1] if quoted else text, evidence, [])
        else:
            # The stricter policy was calibrated on 250 clips. For small catalogs
            # keep the original score scale and demand a stronger absolute match.
            calibrated = strict and len(snapshot) >= 100
            query = self.encoder.query(text) - (0.8 if calibrated else 0.6) * self.topics.queries.mean(axis=0)
            visual = rank(snapshot, query, include_moments=True, calibrated=calibrated,
                          minimum=0.16 if strict and not calibrated else 0.14)
            hits = merge_hits(text, evidence, visual)
        stale = False
        if validate_media:
            verified = []
            for hit in hits:
                path = self.folder / hit["name"]
                try:
                    if not path.is_symlink() and path.is_file() and identity(path.stat()) == identities.get(hit["name"]):
                        digest = hashes.get(hit['name'])
                        if digest is not None:
                            verified.append({**hit, 'sha256': digest})
                except OSError:
                    pass
            stale = len(verified) != len(hits)
            hits = verified
        return (hits if include_moments else [row["name"] for row in hits]), stale

    def coverage(self):
        with self.lock:
            if self.last_sync is None:
                return "STARTING"
            if time.time() - self.last_sync > 180:
                return "STALE"
            return "PARTIAL" if self.errors or len(self.rows) != self.total else "READY"

    def classify(self, name, *, fresh=False, include_frames=False):
        if (not name or name.startswith(".") or Path(name).name != name or "\\" in name
                or Path(name).suffix.lower() not in EXTENSIONS):
            return None
        with self.lock:
            frames, stamp = self.rows.get(name), self.stamps.get(name)
            known_identity = self.identities.get(name)
        path = self.folder / name
        try:
            if path.is_symlink() or not path.is_file():
                return None
            info = path.stat()
            images = None
            if (frames is None or stamp != f"{info.st_size}:{info.st_mtime_ns}"
                    or (known_identity is not None and known_identity != identity(info))):
                if not fresh or not self.allow_reindex:
                    return None
                # A new import can arrive before sync. Only the worker persists vectors.
                images = sample(path)
                frames = self.encoder.frames(images)
            parts = self.evidence.get(name, ()) if (stamp == f"{info.st_size}:{info.st_mtime_ns}"
                     and (known_identity is None or known_identity == identity(info))) else ()
            result = self.topics.classify(frames, parts)
            # Only the authenticated importer needs pixels, and only on the slow path.
            if include_frames and (result["category"] == "Другое" or result["margin"] < 0.035):
                result["montage"] = base64.b64encode(montage(images or sample(path))).decode("ascii")
            if identity(info) != identity(path.stat()):
                return None
            return result
        except (OSError, ValueError):
            return None

    def _forget(self, name):
        with self.lock:
            self.rows.pop(name, None)
            self.timelines.pop(name, None)
            self.stamps.pop(name, None)
            self.identities.pop(name, None)
            self.hashes.pop(name, None)
            self.next_verify.pop(name, None)
            self.evidence.pop(name, None)

    @staticmethod
    def _cached(conn, name):
        row = conn.execute("select vectors, ticks, uniform from clips where name=?", (name,)).fetchone()
        if row is None:
            return None
        data, times, count = row
        try:
            if len(data) > 40 * 512 * 4 or len(times) > 20 * 4:
                return None
            vectors = np.frombuffer(data, '<f4').reshape(-1, 512)
            ticks = np.frombuffer(times, '<f4')
            if (1 <= count <= len(ticks) <= 20 and len(vectors) == 2 * len(ticks)
                    and np.isfinite(vectors).all() and (np.abs(vectors) <= 1.0001).all()
                    and np.isfinite(ticks).all() and (ticks >= 0).all() and (ticks <= 86400).all()):
                return vectors[:count], ticks, vectors
        except (TypeError, ValueError):
            pass
        return None  # Recompute only the damaged record.

    def sync(self, conn):
        started = time.monotonic()
        if self.allow_reindex:
            prepare_index(conn)
        else:
            validate_index(conn)
        paths = {p.name: p for p in self.folder.iterdir() if p.suffix.lower() in EXTENSIONS
                 and not p.name.startswith(".") and not p.is_symlink() and p.is_file()}
        self.total = len(paths)
        self.errors = 0
        stored = {name: (stamp, digest, size) for name, stamp, digest, size in conn.execute(
            "select name,stamp,media_sha256,media_size from clips")}
        for name in (stored.keys() | self.stamps.keys()) - paths.keys():
            self._forget(name)
            if self.allow_reindex:
                with conn:
                    conn.execute("delete from clips where name=?", (name,))
        for name, path in paths.items():
            try:
                info = path.stat()
                stamp = f"{info.st_size}:{info.st_mtime_ns}"
                previous = stored.get(name)
                if (self.identities.get(name) == identity(info) and previous is not None
                        and self.hashes.get(name) == previous[1] and time.monotonic() < self.next_verify.get(name, 0)):
                    continue
                self._forget(name)
                if previous is None and not self.allow_reindex:
                    self.errors += 1
                    continue
                digest, info = fingerprint(path)
                stamp = f"{info.st_size}:{info.st_mtime_ns}"
                cached = self._cached(conn, name) if previous and previous[1:] == (digest, info.st_size) else None
                if cached is None and not self.allow_reindex:
                    self.errors += 1
                    continue
                uniform, ticks, vectors = cached or encode(path, self.encoder)
                after = path.stat()
                if path.is_symlink() or identity(info) != identity(after):
                    self.errors += 1
                    continue
                if self.allow_reindex:
                    with conn:
                        conn.execute("insert or replace into clips values (?, ?, ?, ?, ?, ?, ?)",
                                     (name, stamp, vectors.astype('<f4', copy=False).tobytes(),
                                      ticks.astype('<f4', copy=False).tobytes(), len(uniform), digest, info.st_size))
                with self.lock:
                    self.rows[name] = uniform
                    self.timelines[name] = (vectors, ticks)
                    self.stamps[name] = stamp
                    self.identities[name] = identity(after)
                    self.hashes[name] = digest
                    # Re-hash occasionally even when stat fields are unchanged. Stagger to avoid a whole-catalog burst.
                    self.next_verify[name] = time.monotonic() + 600 + int(digest[:4], 16) % 600
            except Exception as exc:
                self._forget(name)
                self.errors += 1
                LOG.warning("Clip indexing failed (%s), will retry", type(exc).__name__)
        self.topics.calibrate(list(self.rows.values()))
        evidence = load_evidence(Path(self.db).parent, self.stamps, self.hashes) if self.enable_evidence else {}
        postings = build_postings(evidence)
        with self.lock:
            self.evidence = evidence
            self.postings = postings
            self.sync_ms = round((time.monotonic() - started) * 1000)
            self.last_sync = time.time()

    def run(self):
        target = self.db if self.allow_reindex else Path(self.db).resolve().as_uri() + '?mode=ro'
        with closing(sqlite3.connect(target, uri=not self.allow_reindex)) as conn:
            while True:
                try:
                    self.sync(conn)
                except (OSError, sqlite3.Error) as exc:
                    LOG.warning("Index sync unavailable (%s)", type(exc).__name__)
                time.sleep(60)
