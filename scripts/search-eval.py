"""Compare both retrieval policies on one frozen snapshot. No user/account data."""
import argparse
import csv
import resource
import json
import sqlite3
import time
from pathlib import Path

import numpy as np
from encoder import Encoder
from indexer import Index


def legacy_rank(rows, query):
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


def evaluate(index, ids, cases, legacy, strict=False):
    rows = list(index.rows.items())
    timings, warm = [], []
    found = missed = absent = incorrect = timed = reached = 0
    for case in cases:
        query = case["query"]
        expected = {int(x) for x in case["expected"].split(",") if x != "-"}
        if not expected.issubset(ids.values()):
            raise ValueError("Annotation is outside the evaluation catalog")
        index.encoder.query.cache_clear()
        for latencies in (timings, warm):
            start = time.perf_counter_ns()
            if legacy:
                names = legacy_rank(rows, index.encoder.query(query))
            else:
                hits = index.search(query, include_moments=True, strict=strict)
                names = [h["name"] for h in hits]
            latencies.append((time.perf_counter_ns() - start) / 1e6)
        if not expected:
            absent += 1
            incorrect += bool(names)
            continue
        target = next((i for i, name in enumerate(names[:5]) if ids[name] in expected), None)
        found += target is not None
        missed += target is None
        if not legacy and case["from"]:
            timed += 1
            if target is not None:
                reached += float(case["from"]) <= hits[target]["atSec"] <= float(case["to"])
    return dict(positive=found+missed, hit5=found, absent=absent, false=incorrect,
                windows=timed, reached=reached,
                p50=round(float(np.median(timings)), 3),
                p95=round(float(np.percentile(timings, 95)), 3),
                cached_p95=round(float(np.percentile(warm, 95)), 3))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--text-only", action="store_true", help="Evaluate prepared vectors without loading the vision tower")
    args = parser.parse_args()
    root = Path("/work")
    ids = {x["name"]: x["id"] for x in json.loads((root / "catalog.json").read_text())}
    started = time.monotonic()
    index = Index(Encoder(with_vision=not args.text_only))
    startup_seconds = round(time.monotonic() - started, 3)
    with sqlite3.connect("file:/work/clip-v2.sqlite?mode=ro", uri=True) as db:
        for name in ids:
            uniform, ticks, vectors = index._cached(db, name)
            index.rows[name] = uniform
            index.timelines[name] = vectors, ticks
    print("Videos, uniform frames, all frames:", len(ids), sum(map(len, index.rows.values())),
          sum(len(t) for _, t in index.timelines.values()))
    # Exclude one-time model and reference prompt initialization for both.
    index.search("прогрев модели")
    current_rss = next(line for line in Path('/proc/self/status').read_text().splitlines() if line.startswith('VmRSS:'))
    print('Model mode', 'text-only' if args.text_only else 'full', 'startup_sec', startup_seconds, current_rss,
          'peak_rss_kib', resource.getrusage(resource.RUSAGE_SELF).ru_maxrss, flush=True)
    for filename in ("search-queries.csv", "search-holdout.csv"):
        with Path(__file__).with_name(filename).open(encoding="utf-8-sig") as file:
            cases = list(csv.DictReader(file, delimiter=";"))
        for split in dict.fromkeys(q["split"] for q in cases):
            for mode in ("v1", "v2", "strict"):
                result = evaluate(index, ids, [q for q in cases if q["split"] == split], mode=="v1", mode=="strict")
                print(filename, split, mode, json.dumps(result))


if __name__ == "__main__":
    main()
