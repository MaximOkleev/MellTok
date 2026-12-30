"""Read local Y9 evidence. No database or Docker access."""
import csv
import json
from pathlib import Path
import sys


def report(root):
    def read(name):
        return json.loads((root / (name + ".json")).read_text())

    def numbers(name, rows):
        queries = [row for row in rows if row.partition("|")[0].isdigit() and "manual_uploads" not in row]
        print(name, sum(int(q.split("|")[0]) for q in queries), "SELECTs, ms",
              [float(q.split("|")[1]) for q in queries if "v1_0.id" in q][:4])

    monitors = []
    for path in sorted(root.glob("*.tsv")):
        with path.open() as f:
            monitors.append(list(csv.DictReader(f, delimiter="\t")))
    assert len(monitors) == 4
    for result in read("results"):
        n, k = result["n"], result["viewers"]
        phase = read(f"phase-{n}-{k}")
        if k == 1:
            print(n, read(f"checks-{n}"))
            for name, rows in read(f"queries-{n}").items():
                numbers(name, rows)
        cpu = ram = 0
        for rows in monitors:
            # Bracket each interval with complete cgroup samples (timestamps truncated to seconds).
            lo = max(i for i, row in enumerate(rows) if int(row["epoch"]) < phase["start"])
            hi = next((i for i, row in enumerate(rows) if int(row["epoch"]) >= phase["end"]), len(rows)-1)
            assert hi > lo and int(rows[hi]["epoch"]) >= phase["end"] - 4
            cpu += (int(rows[hi]["cpu_us"])-int(rows[lo]["cpu_us"])) / 1e6 / (
                int(rows[hi]["epoch"])-int(rows[lo]["epoch"]))
            ram += max(int(r["mem_bytes"]) for r in rows[lo:hi+1])
        print(n, k, result["search"], result["feed"], round(cpu, 2), round(ram/2**20), result["errors"])


if __name__ == "__main__":
    for directory in sys.argv[1:]:
        report(Path(directory))
