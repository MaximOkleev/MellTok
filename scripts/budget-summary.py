"""Aggregate one stage 39 evidence directory. No external dependencies."""
import argparse
import csv
from collections import Counter, defaultdict
import json
from math import ceil
from pathlib import Path
from statistics import mean

MIB = 1024**2


def stats(values):
    values = sorted(values)
    return dict(n=len(values), mean=round(mean(values), 2),
                p95=round(values[ceil(len(values)*.95)-1], 2), max=round(values[-1], 2))


def traffic(rows):
    by_action = defaultdict(list)
    for row in rows:
        by_action[row["action"]].append(float(row["ms"]))
    errors = [row for row in rows if not 200 <= int(row["status"]) < 300]
    transferred = sum(int(r["bytes"]) for r in rows)
    first = min(float(r["epoch"]) - float(r["ms"])/1000 for r in rows)
    last = max(float(r["epoch"]) for r in rows)
    return dict(requests=len(rows), errors=len(errors), errorPct=round(100*len(errors)/len(rows), 4),
                statuses=dict(Counter(r["status"] for r in rows)), seconds=round(last-first, 2),
                bytes=transferred, Mbps=round(transferred*8/(last-first)/1e6, 3),
                ms=stats([float(r["ms"]) for r in rows]), actions={k: stats(v) for k,v in by_action.items()})


def summary(folder):
    def read(name):
        return json.loads((folder / (name + ".json")).read_text())

    with (folder / "http.csv").open(newline="") as file:
        rows = list(csv.DictReader(file))
    by_phase = defaultdict(list)
    for row in rows:
        phase = row["phase"]
        # The final administrator logout can occur after an independent quota test.
        if (phase.startswith("online-") and row["action"] == "logout"
                and by_phase[phase] and by_phase[phase][-1]["action"] == "job"):
            phase = "teardown"
        by_phase[phase].append(row)
    result = dict(total=traffic(rows), phases={k: traffic(v) for k,v in by_phase.items()},
                  resources={}, disk={}, complete=False)
    for count in (1, 3, 5):
        group = [r for r in rows if r["phase"].startswith("offline-") and r["phase"].endswith("-"+str(count))]
        if group:
            data = traffic(group)
            # Ignore gaps between repetitions when reporting aggregate throughput.
            data["seconds"] = round(sum(s["seconds"] for k,s in result["phases"].items()
                                        if k.startswith("offline-") and k.endswith("-"+str(count))), 2)
            data["Mbps"] = round(8*data["bytes"]/data["seconds"]/1e6, 3)
            result[f"viewers{count}"] = data
    totals = defaultdict(dict)
    limits = read("limits")
    for service, config in limits["containers"].items():
        with (folder / (service + ".tsv")).open() as file:
            data = [dict((k, int(v)) for k,v in row.items()) for row in csv.DictReader(file, delimiter="\t")]
        cpu = []
        gaps = []
        for a,b in zip(data, data[1:]):
            dt = b["epoch"] - a["epoch"]
            gaps.append(dt)
            assert dt > 0
            cores = (b["cpu_us"] - a["cpu_us"]) / 1e6 / dt
            cpu.append(cores)
            for second in range(a["epoch"], min(b["epoch"], a["epoch"]+4)):
                totals[second][service] = (a["mem_bytes"]/MIB,
                                           (a["mem_bytes"]-a["inactive_file"])/MIB, cores)
        result["resources"][service] = dict(limitMiB=config["memory"]/MIB, maxGap=max(gaps),
            peakMiB=round(max(r["peak_bytes"] for r in data)/MIB, 2),
            sampledMiB=stats([r["mem_bytes"]/MIB for r in data]), cpuCores=stats(cpu),
            oomKills=max(r["oom_kill"] for r in data))
    common = {t:d for t,d in totals.items() if len(d)==len(limits["containers"])}
    for index,key in enumerate(["memoryMiB", "workingMiB", "cpuCores"]):
        values = {t:sum(x[index] for x in d.values()) for t,d in common.items()}
        result[key] = stats(values.values())
        for phase,batch in by_phase.items():
            first = min(float(r["epoch"]) - float(r["ms"])/1000 for r in batch)
            last = max(float(r["epoch"]) for r in batch)
            samples = [v for t,v in values.items() if first <= t <= last]
            if samples:
                result["phases"][phase][key] = stats(samples)
    image_bytes = sum(c["bytes"] for c in limits["containers"].values())
    for file in sorted(folder.glob("disk-*.json")):
        sizes = read(file.stem)
        result["disk"][file.stem] = dict(volumes=sizes, images=image_bytes,
                                          remainingBeforeOS=limits["diskBudget"]-sum(sizes.values())-image_bytes)
    for name in ["states","outage","recovered","quota"]:
        if (folder / (name+".json")).exists():
            result[name] = read(name)
    result["complete"] = all(k in result for k in ("states","outage","recovered"))
    if result["complete"]:
        if any(s != "0 false running" for s in result["states"].values()):
            raise ValueError("Unexpected server state")
        if result["recovered"]["status"] != "READY" or result["recovered"]["ready"] != 3:
            raise ValueError("Incomplete worker recovery")
        if any(c["oomKills"] for c in result["resources"].values()):
            raise ValueError("OOM during run")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    folder = parser.parse_args().folder
    result = summary(folder)
    (folder / "summary.json").write_text(json.dumps(result, indent=2)+"\n")
    for phase, values in result["phases"].items():
        print(phase, values["requests"], values["errors"], values["ms"]["p95"], values["Mbps"])
    print(result["resources"])
    print("Combined:", result["memoryMiB"], result["cpuCores"])
    print("Complete records:", result["complete"])
