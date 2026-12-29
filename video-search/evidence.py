"""Only closed-vocabulary labels and seek times leave the local text index."""
import json
import math
import re
from pathlib import Path


def tokens(text):
    return re.findall(r"[а-яa-z0-9]+", text.casefold().replace("ё", "е"))


KEYWORDS = {
    "школа": ("школа", "школе", "урок", "учитель", "экзамен"),
    "игры": ("геймплей", "майнкрафт", "minecraft", "роблокс", "dota"),
    "еда": ("пицца", "пиццу", "бургер", "рецепт", "готовим"),
    "животные": ("кошка", "кошки", "котенок", "собака", "щенок"),
    "транспорт": ("автомобиль", "автобус", "водитель", "машина", "поезд"),
    "спорт": ("футбол", "баскетбол", "хоккей", "стадион"),
    "музыка": ("концерт", "гитара", "пианино", "музыкант"),
    "кино": ("кинотеатр", "сериал", "фильм", "фильма"),
    "работа": ("работа", "работе", "начальник", "офис"),
}


def text_tags(parts):
    words = {word for part in parts for word in tokens(part["text"])}
    return [label for label, terms in KEYWORDS.items() if not words.isdisjoint(terms)]


def topic_sources(details, parts):
    """Keep provenance for human review, never include the underlying text."""
    groups = {"scene": list(dict.fromkeys(details))}
    for channel, label in (("frame", "ocr"), ("speech", "speech")):
        groups[label] = text_tags(p for p in parts if p["source"] == channel)
    return groups


def load_evidence(folder, stamps, hashes=None):
    try:
        path = Path(folder) / "evidence.json"
        if path.is_symlink() or path.stat().st_size > 64 * 1024**2:
            return {}
        data = json.loads(path.read_text(encoding="utf8"))
        return {name: [p for p in row["parts"] if isinstance(p.get("text"), str)
                       and p.get("source") in ("frame", "speech")
                       and isinstance(p.get("start"), (int, float))
                       and math.isfinite(p["start"]) and 0 <= p["start"] <= 86400]
                for name, row in data.items() if name in stamps and stamps[name] == row["stamp"]
                and (hashes is None or hashes.get(name) is not None and row.get("sha256") == hashes[name])}
    except (OSError, ValueError, TypeError, KeyError, AttributeError):
        return {}


def build_postings(evidence, limit=500_000):
    """Fall back to scanning on large vocabularies instead of publishing a partial index."""
    postings = {}
    count = 0
    for name, parts in evidence.items():
        for part in parts:
            for word in tokens(part["text"]):
                if len(word) < 4:
                    continue
                names = postings.setdefault(word, set())
                if name not in names:
                    count += 1
                    if count > limit:
                        return None
                    names.add(name)
    return postings


def candidates(text, evidence, postings):
    words = {word for word in tokens(text) if len(word) >= 4}
    if not words:
        return {}
    if postings is None:
        return evidence.copy()
    smallest = min((postings.get(word, ()) for word in words), key=len)
    if len(smallest) * 2 >= len(evidence):
        return evidence.copy()
    return {name: evidence[name] for name in smallest if name in evidence}


def literal_matches(parts, words):
    tail = []
    end = None
    for part in parts:
        speech = part["source"] == "speech"
        if not speech or not isinstance(end, (int, float)) or not 0 <= part["start"] - end < 0.6:
            tail = []
        terms = tokens(part["text"])
        times = part.get("starts")
        # Older snapshots only have segment timestamps. Reject invalid word alignments.
        if (speech and isinstance(times, list) and len(times) == len(terms)
                and isinstance(part.get("end"), (float, int))
                and all(isinstance(t, (int, float)) and part["start"] <= t <= part["end"] <= 86400 for t in times)
                and times == sorted(times)):
            window = tail + [(word, dict(part, start=t)) for word, t in zip(terms, times)]
        else:
            window = tail + [(word, part) for word in terms]
        for i in range(len(window) - len(words) + 1):
            if [x[0] for x in window[i:i + len(words)]] == words:
                yield window[i][1]
                break
        tail = window[-(len(words) - 1):] if len(words) > 1 else []
        end = part.get("end") if speech else None


def merge_hits(text, evidence, visual):
    """Prefer a literal phrase without crossing speech gaps. Never expose its text."""
    words = tokens(text)
    if not words or max(map(len, words)) < 4:
        return visual
    order = {row["name"]: i for i, row in enumerate(visual)}
    matched = {}
    for name, parts in evidence.items():
        hits = list(literal_matches(parts, words))
        if not hits:
            continue
        first = min(hits, key=lambda p: p["start"])
        at = first["start"]
        sources = {p["source"] for p in hits if abs(p["start"] - at) <= 2}
        if name in order and abs(visual[order[name]]["atSec"] - at) <= 2:
            sources.add("frame")
        matched[name] = dict(name=name, atSec=round(at, 3),
                             source="both" if len(sources) > 1 else first["source"])
    ranked = sorted(matched.values(), key=lambda row: (
        row["name"] not in order, row["source"] != "both", order.get(row["name"], 100), row["name"]))
    return (ranked + [row for row in visual if row["name"] not in matched])[:100]
