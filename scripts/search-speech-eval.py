"""Offline 20-video pilot. Only aggregate counts and timings may leave the process.

Run inside video-search with PYTHONPATH=/app, read-only /models, /speech and
/work, and no network. The separately annotated prompts never enter this repo.
"""
import json
import math
import re
import sqlite3
import statistics
import sys
import time
import unicodedata
from contextlib import closing
from pathlib import Path


# Frozen from visual review before matching. One designated target per prompt.
VISUAL = (
    (102, "двое мужчин сидят за деревянным столом"),
    (197, "мужчина идёт по дорожке на кладбище"),
    (52, "деньги на парте в классе"),
    (84, "маленькая белая собака возле стола"),
    (132, "рабочие у движущегося жёлтого станка на заводе"),
    (130, "ряды учеников в полном школьном классе"),
    (117, "раскрытая книга"),
    (184, "инвалидная коляска в гостиной"),
    (198, "мужчина на балконе многоэтажки"),
    (167, "мужчина у синего деревянного дома"),
)
# Same six negative prompts as the development split in search-queries.csv.
ABSENT = (
    "космическая станция на орбите", "дельфины под водой", "гонки на верблюдах",
    "авианосец в море", "балерина на льду", "суши с лососем на черной тарелке",
)


def words(text):
    normalized = unicodedata.normalize("NFKC", text).casefold().replace("ё", "е")
    return re.findall(r"[^\W_]+", normalized)


def tokenize(segments):
    # Match across chunks split by the 3 s limit, but never across a speech gap.
    tokens, starts = [], []
    previous = None
    for row in segments:
        start, end = float(row["start"]), float(row["end"])
        if not (0 <= start < end and math.isfinite(end)) or previous is not None and previous > start:
            raise ValueError("Invalid timestamp")
        if previous is not None and start - previous >= 0.6:
            tokens.append(None)
            starts.append(None)
        parts = words(row["text"])
        tokens.extend(parts)
        starts.extend([start] * len(parts))
        previous = end
    return tokens, starts


def speech_matches(text, corpus):
    phrase = words(text)
    if not phrase:
        return []
    hits = []
    for name, (tokens, starts) in corpus.items():
        for i in range(len(tokens) - len(phrase) + 1):
            if tokens[i:i + len(phrase)] == phrase:
                hits.append({"name": name, "atSec": starts[i], "source": "speech"})
                break
    return sorted(hits, key=lambda hit: (hit["atSec"], hit["name"]))


def merge(spoken, frames):
    # The exact phrase takes precedence and supplies the jump time on overlaps.
    names = {hit["name"] for hit in spoken}
    return spoken + [hit for hit in frames if hit["name"] not in names]


def evaluate(cases, corpus, frame_search):
    groups = ("speech", "visual", "absent", "all")
    methods = ("frames", "speech", "combined")
    totals = {
        group: {method: dict(positive=0, hit_at_5=0, absent=0, false_answers=0,
                             timed=0, timed_hit_at_5=0, in_interval=0, elapsed=[])
                for method in methods}
        for group in groups
    }
    for kind, query, target, limits in cases:
        start = time.perf_counter_ns()
        frames = frame_search(query)
        middle = time.perf_counter_ns()
        spoken = speech_matches(query, corpus)
        end = time.perf_counter_ns()
        combined = merge(spoken, frames)
        elapsed = (middle - start, end - middle, time.perf_counter_ns() - start)
        for method, hits, ns in zip(methods, (frames, spoken, combined), elapsed):
            hit = next((h for h in hits[:5] if h["name"] == target), None)
            for group in (kind, "all"):
                row = totals[group][method]
                row["elapsed"].append(ns / 1e6)
                if target is None:
                    row["absent"] += 1
                    row["false_answers"] += int(bool(hits))
                else:
                    row["positive"] += 1
                    row["hit_at_5"] += int(hit is not None)
                if limits is not None:
                    row["timed"] += 1
                    if hit is not None:
                        row["timed_hit_at_5"] += 1
                        row["in_interval"] += int(limits[0] <= hit["atSec"] <= limits[1])

    def percent(count, n):
        return round(count * 100 / n, 2) if n else None

    for methods_by_group in totals.values():
        for row in methods_by_group.values():
            latencies = sorted(row.pop("elapsed"))
            row["median_ms"] = round(statistics.median(latencies), 3)
            row["p95_ms"] = round(latencies[math.ceil(0.95 * len(latencies)) - 1], 3)
            row["hit_at_5_pct"] = percent(row["hit_at_5"], row["positive"])
            row["false_answers_pct"] = percent(row["false_answers"], row["absent"])
            row["interval_pct_all_spoken"] = percent(row["in_interval"], row["timed"])
            row["interval_pct_correct_clips"] = percent(row["in_interval"], row["timed_hit_at_5"])
    return totals


def main():
    import numpy as np
    from encoder import Encoder
    from indexer import Index

    def read(path):
        return json.loads(Path(path).read_text(encoding="utf-8-sig"))

    segments = read("/speech/segments.json")
    heard = read("/work/heard.json")
    ids = {int(row["id"]): row["name"] for row in read("/work/catalog.json")
           if row["name"] in segments}
    if len(segments) != 20 or len(ids) != 20 or len(heard) != 10 or set(ids.values()) != set(segments):
        raise ValueError("Unexpected sample size")
    cases = [("visual", q, ids[i], None) for i, q in VISUAL]
    for row in heard:
        limits = float(row["from"]), float(row["to"])
        if not (0 <= limits[0] < limits[1] and math.isfinite(limits[1]) and words(row["q"])):
            raise ValueError("Invalid spoken annotation")
        cases.append(("speech", row["q"], ids[int(row["id"])], limits))
    cases.extend(("absent", q, None, None) for q in ABSENT)

    corpus = {name: tokenize(rows) for name, rows in segments.items()}
    index = Index(Encoder())
    with closing(sqlite3.connect("file:/work/clip-v2.sqlite?mode=ro", uri=True)) as db:
        for name in sorted(corpus):
            raw, times = db.execute("SELECT vectors,ticks FROM clips WHERE name=?", (name,)).fetchone()
            ticks = np.frombuffer(times, np.float32)
            vectors = np.frombuffer(raw, np.float32).reshape(-1, 512)
            if not len(ticks) or len(vectors) != 2 * len(ticks):
                raise ValueError("Invalid frame index")
            index.timelines[name] = vectors, ticks
    report = evaluate(cases, corpus, lambda q: index.search(q, include_moments=True))
    index.evidence = {name: [dict(s, source="speech") for s in rows] for name, rows in segments.items()}
    hybrid = evaluate(cases, corpus, lambda q: index.search(q, include_moments=True))
    report["live_policy"] = hybrid["all"]["frames"]
    print(json.dumps(report, allow_nan=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        # A diagnostic might include a private prompt or an internal filename.
        sys.exit("Pilot failed: " + type(exc).__name__)
