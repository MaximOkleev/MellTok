"""Read-only local benchmark. Mount /videos, /models and /new read-only, use no network."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
import json
from pathlib import Path
import resource
import sqlite3
import tempfile
import threading
import time

import av
import numpy as np
from encoder import Encoder
from indexer import Index

# Use a private database copy so sync can never write to the real catalog.
with tempfile.TemporaryDirectory() as work:
    cache = Path(work) / "clip-v2.sqlite"
    with closing(sqlite3.connect("file:/new/clip-v2.sqlite?mode=ro", uri=True)) as src, closing(sqlite3.connect(cache)) as dst:
        src.backup(dst)
    (Path(work) / "evidence.json").write_bytes(Path("/new/evidence.json").read_bytes())
    index = Index(Encoder(), db=str(cache))
    with closing(sqlite3.connect(cache)) as db:
        index.sync(db)
    if index.errors or not index.rows:
        raise RuntimeError("Unable to warm catalog")
    index.search("город")
    names = sorted(index.rows)
    start = threading.Barrier(3)

    def decode():
        start.wait()
        count = 0
        for name in names[:10]:
            with av.open(str(index.folder / name)) as media:
                for frame in media.decode(video=0):
                    count += 1
                    if frame.time is not None and frame.time >= 1:
                        break
        return count

    def refresh():
        start.wait()
        with closing(sqlite3.connect(cache)) as db:
            for name in names[:3]:
                index._forget(name)
                db.execute("delete from clips where name=?", (name,))
            db.commit()
            index.sync(db)
        return index.sync_ms

    with ThreadPoolExecutor(max_workers=2) as pool:
        playback = pool.submit(decode)
        indexing = pool.submit(refresh)
        start.wait()
        elapsed = []
        for i in range(300):
            before = time.monotonic()
            index.search(("собака", "город", "автомобиль", "лес")[i % 4])
            elapsed.append(1000 * (time.monotonic() - before))
        frames = playback.result()
        sync = indexing.result()
    if not frames or index.errors or set(names) != set(index.rows):
        raise RuntimeError("Catalog changed during load test")
    print(json.dumps(dict(clips=len(names), frames=frames, requests=len(elapsed), sync_ms=sync,
                          peak_mib=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024, 1),
                          p50_ms=round(float(np.median(elapsed)), 2),
                          p95_ms=round(float(np.percentile(elapsed, 95)), 2))))
