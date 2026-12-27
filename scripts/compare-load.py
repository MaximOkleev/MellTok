"""Validate matched load-test runs and export endpoint measurements to CSV."""
import argparse
import csv
import json
import math
from pathlib import Path


def check(condition, message):
    if not condition:
        raise ValueError(message)


def same(left, right, path):
    if isinstance(left, dict):
        check(left.keys() == right.keys(), "Different fields at " + path)
        for key in left:
            same(left[key], right[key], path + "/" + key)
    elif isinstance(left, list):
        check(len(left) == len(right), "Different row count at " + path)
        for i, (a, b) in enumerate(zip(left, right)):
            same(a, b, f"{path}[{i}]")
    elif isinstance(left, (float, int)):
        check(math.isclose(left, right, abs_tol=1e-8), f"{path}: {left} vs {right}")
    else:
        check(left == right, f"{path}: {left} vs {right}")


def normalize(stats):
    # The old implementation broke ties arbitrarily. Compare the ranking metric for
    # every slot, including ties at the cutoff. Compare non-ranking fields directly.
    result = dict(stats)
    for name, field in (
        ("topByLikes", "likes"), ("topByQuality", "qualityScore"), ("topByRating", "rating"),
        ("topByFavorites", "favorites"), ("topByViews", "views"), ("controversialVideos", "reports"),
        ("topTags", "total"), ("topCategories", "total")
    ):
        result[name] = [row[field] for row in stats[name]]
    result["categoryWatchTime"] = sorted(stats["categoryWatchTime"], key=lambda r: r["name"])
    return result


def compare(old, new):
    n = new["size"]
    check(old["size"] == n and old["views"] == new["views"], "Dataset mismatch")
    check(old["metrics"].keys() == new["metrics"].keys(), "Different endpoint sets")
    for key, metrics in new["metrics"].items():
        previous = old["metrics"][key]
        check(all(previous[k] == metrics[k] for k in ("n", "parallel")), "Different load at " + key)
        check(metrics["errors"] == 0, f"{n}/{key}: {metrics['status']}")
    for key in ("latest", "history"):
        page = new["pages"][key]
        check(page["checked"] == page["expected"], "Use --full-pages to verify " + key)
    for key in ("спорт", "тег_1%"):
        check(new["pages"][key]["exact"], "Inexact tag " + key)
    before, after = old["checks"], new["checks"]
    for key in ("latest", "history", "popular", "rating"):
        same(before[key], after[key], f"{n}/{key}")
    stats = after["stats"]
    expected = dict(videos=n, users=101, views=3*n+n//7, favorites=n//8+n//17,
                    likes=n//3+n//29, reports=n//53)
    for key, count in expected.items():
        same(count, stats[key], f"{n}/stats/{key}")
        if key != "users":
            same(count, sum(row[key] for row in after["categories"]), f"{n}/categories/{key}")
    if before["categories"] is not None:
        same({r["name"]: r for r in before["categories"]},
             {r["name"]: r for r in after["categories"]}, f"{n}/categories")
    if before["stats"] is not None:
        same(normalize(before["stats"]), normalize(stats), f"{n}/stats")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    rows = []
    for n in (250, 10000, 100000):
        old, new = (json.loads((root / f"{n}.json").read_text(encoding="utf-8"))
                    for root in (args.before, args.after))
        compare(old, new)
        for key in old["metrics"]:
            for doc in (old, new):
                metrics = doc["metrics"][key]
                rows.append(dict(videos=n, schema=doc["version"], endpoint=key, **metrics,
                                 http=json.dumps(metrics["status"], sort_keys=True)))
                del rows[-1]["status"]
    with args.output.open("x", encoding="utf-8", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(f"Compared three sizes, exported {len(rows)} rows to {args.output}")


if __name__ == "__main__":
    main()
