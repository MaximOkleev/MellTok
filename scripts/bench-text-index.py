"""Compare exact text results and query latency on synthetic captions without media or models."""
import argparse
import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "video-search"))
from evidence import build_postings, candidates, merge_hits


def measure(action, runs=5):
    durations = []
    for _ in range(runs):
        start = time.perf_counter()
        result = action()
        durations.append((time.perf_counter() - start) * 1000)
    return result, round(statistics.median(durations), 3)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--clips", type=int, default=10000)
    args = parser.parse_args()
    if not 1 <= args.clips <= 100000:
        parser.error("--clips must be between 1 and 100000")
    data = {str(i): [dict(source="speech", text=f"обзор города номер {1000+i%1000}", start=1)]
            for i in range(args.clips)}
    postings, build = measure(lambda: build_postings(data), 3)
    print(f"clips={len(data)} build_ms={build} indexed={postings is not None}")
    for query in ["города номер 1000", "природа", "обзор города"]:
        full, baseline = measure(lambda: merge_hits(query, data, []))
        subset, latency = measure(lambda: merge_hits(query, candidates(query, data, postings), []))
        if full != subset:
            raise RuntimeError("Result mismatch")
        print(f"{query}: hits={len(full)} full_ms={baseline} indexed_ms={latency}")


if __name__ == "__main__":
    main()
