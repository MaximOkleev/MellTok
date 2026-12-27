"""Repeatable HTTP + SQL benchmark on throwaway PostgreSQL and backend containers.

Run with Python 3.11+ and requests. No connection to the running MellTok project.
Only sanitized plans/aggregates from the synthetic catalog are written to disk.
"""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import json
import math
import os
from pathlib import Path
import re
import secrets
import statistics
import subprocess
import threading
import time
from urllib.parse import quote

import requests

ROOT = Path(__file__).resolve().parents[1]
SQL = Path(__file__).with_name("load-fixture.sql").read_text(encoding="utf-8")
CASES = {
    "feed": "videos/feed?limit=20",
    "latest": "videos/latest?limit=20",
    "history": "videos/library/history?limit=20",
    "popular": "videos/popular?limit=20",
    "rating": "videos/search?sort=rating&size=20&page=0",
    "tag": "videos/search?tag=" + quote("спорт") + "&sort=latest&size=20&page=0",
    "recommended": "videos/recommended?limit=20",
    "categories": "admin/stats/categories",
    "stats": "admin/stats",
}
MIX = ("latest", "history", "feed", "recommended", "tag", "popular", "latest", "rating")
# SELECT 1 (pool validation), BEGIN/COMMIT and measurement queries are not application SQL.
COUNTERS = """
SELECT coalesce(sum(calls),0)::bigint,coalesce(sum(rows),0)::bigint,
       coalesce(round(sum(total_exec_time)::numeric,2),0)
FROM pg_stat_statements
WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database())
 AND query ~* '^(select |insert |update |delete |with )'
 AND query NOT ILIKE '%pg_stat_statements%' AND query NOT IN ('SELECT $1', 'select $1')
"""


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def session():
    s = requests.Session()
    s.trust_env = False
    s.headers["X-MellTok-Request"] = "1"
    return s


class Rig:
    def __init__(self, image):
        self.name = "melltok_load_" + secrets.token_hex(8)
        self.env = os.environ.copy()
        for key in ("POSTGRES_PASSWORD", "JWT_SECRET", "IMPORT_TOKEN", "ADMIN_PASSWORD"):
            self.env["SMOKE_" + key] = secrets.token_hex(32)
        self.env["LOAD_IMAGE"] = image
        self.client = session()
        self.thread = threading.local()

    def compose(self, *args, data=None, quiet=False):
        result = subprocess.run(
            ["docker", "compose", "-p", self.name, "-f", "docker-compose.smoke.yml",
             "-f", "docker-compose.load.yml", *args], env=self.env, cwd=ROOT, check=True,
            input=data.encode() if data is not None else None, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE if quiet else None)
        return result.stdout.decode("utf8", errors="replace").strip()

    def sql(self, sql, *options):
        return self.compose("exec", "-T", "-e", "PGAPPNAME=melltok_load_fixture", "postgres",
                            "psql", "-XqAt", "-U", "melltok", "-d", "melltok", "-v",
                            "ON_ERROR_STOP=1", *options, data=sql)

    @contextmanager
    def run(self, size):
        print(f"Starting {self.name}, videos={size}", flush=True)
        try:
            self.compose("up", "-d", "--wait", "--wait-timeout", "160", "--pull", "never",
                         "--no-build", "backend")
            addr = self.compose("port", "backend", "8080")
            require(re.fullmatch(r"127\.0\.0\.1:\d+", addr), "Expected a temporary loopback port")
            self.base = "http://" + addr
            self.sql(SQL, "-v", "size=" + str(size))
            reply = self.client.post(self.base + "/api/auth/login", timeout=15, json=dict(
                username="smoke-admin", password=self.env["SMOKE_ADMIN_PASSWORD"]))
            require(reply.status_code == 200 and reply.json()["id"] == 1, "Fixture login failed")
            self.client.headers["X-MellTok-User"] = "1"
            yield
        finally:
            self.client.close()
            self.compose("down", "-v", "--timeout", "8", quiet=True)

    def request(self, path):
        if not hasattr(self.thread, "client"):
            self.thread.client = session()
            self.thread.client.cookies.update(self.client.cookies)
            self.thread.client.headers["X-MellTok-User"] = "1"
        t0 = time.perf_counter()
        try:
            response = self.thread.client.get(self.base + "/api/" + path, timeout=(5, 65))
            elapsed = (time.perf_counter() - t0) * 1000
            status = response.status_code
            data = response.json() if status == 200 else None
            if status == 200 and not data:
                status = "empty"
            return status, elapsed, data
        except (ValueError, requests.RequestException) as exc:
            return type(exc).__name__, (time.perf_counter() - t0) * 1000, None

    def heap(self):
        reply = self.client.get(self.base + "/actuator/metrics/jvm.memory.used?tag=area:heap", timeout=4)
        reply.raise_for_status()
        return round(reply.json()["measurements"][0]["value"] / 2**20, 1)

    def measure(self, key, repeats, workers):
        # The admin summary is cached for 60 s. Measure a single uncached build only.
        if key == "stats":
            repeats = workers = 1
        if key == "categories":
            workers = 1
            repeats = min(5, repeats)
        if key == "mixed":
            # One logged-in viewer, concurrent HTTP clients with independent connections.
            paths = [CASES[name] for name in MIX] * repeats
            repeats = len(paths)
            workers = len(MIX)
        else:
            paths = [CASES[key]] * repeats
        heap = []
        stop = threading.Event()

        def sample():
            while not stop.wait(0.25):
                try:
                    heap.append(self.heap())
                except (requests.RequestException, ValueError):
                    break

        with ThreadPoolExecutor(max_workers=workers) as pool:
            if key != "stats":
                warmup = paths[:len(MIX)] if key == "mixed" else [paths[0]] * (1 if key == "categories" else 4)
                list(pool.map(self.request, warmup))
            self.sql("SELECT pg_stat_statements_reset();")
            heap.append(self.heap())
            monitor = threading.Thread(target=sample, daemon=True)
            monitor.start()
            try:
                begin = time.perf_counter()
                results = list(pool.map(self.request, paths))
                seconds = time.perf_counter() - begin
            finally:
                stop.set()
                monitor.join()
            heap.append(self.heap())
        calls, rows, sql_ms = map(float, self.sql(COUNTERS).split("|"))
        codes = dict(Counter(str(status) for status, _, _ in results))
        lat = sorted(ms for status, ms, _ in results if status == 200)
        metrics = dict(n=repeats, parallel=workers, status=codes,
                       errors=repeats-len(lat), error_pct=round(100*(1-len(lat)/repeats), 2),
                       median_ms=round(statistics.median(lat), 2) if lat else None,
                       p95_ms=round(lat[math.ceil(0.95*len(lat))-1], 2) if lat else None,
                       ok_per_sec=round(len(lat)/seconds, 2), sql_calls=round(calls/repeats, 2),
                       sql_rows=round(rows/repeats, 2), sql_ms=round(sql_ms/repeats, 2),
                       peak_heap_mib=max(heap), heap_samples=len(heap))
        print(key, metrics["median_ms"], metrics["p95_ms"], codes,
              "sql", metrics["sql_calls"], "heap", max(heap), flush=True)
        return metrics, results[0][2]

    def plans(self):
        # Record actual bound Hibernate plans outside the timed interval. No statement text,
        # literals, parameter values or server logs are saved in the report.
        self.sql("ALTER SYSTEM SET auto_explain.log_min_duration='2ms'; SELECT pg_reload_conf();")
        time.sleep(0.7)
        captured = {}
        offset = 0
        for key in ("rating", "popular", "recommended", "tag", "categories"):
            self.request(CASES[key])
            time.sleep(0.15)
            log = self.compose("logs", "--no-color", "--no-log-prefix", "postgres")
            plans = extract_plans(log[offset:])
            offset = len(log)
            captured[key] = sorted(plans, key=lambda x: -x["ms"])[:4]
        self.sql("ALTER SYSTEM RESET auto_explain.log_min_duration; SELECT pg_reload_conf();")
        return captured

    def pages(self, size, full):
        def read(path):
            status, _, data = self.request(path)
            require(status == 200 and data is not None, f"Bad page HTTP {status}")
            return data

        def walk(library):
            expected = (list(range(size, 0, -1)) if not library else
                        sorted(range(7, size+1, 7), key=lambda x: (x % 40, -x)))
            result = []
            cursor = ""
            count = 0
            step = 100 if library else 50
            while len(result) < len(expected):
                if library:
                    page = read("videos/library/history?limit=100" + cursor)
                    rows = page["items"]
                    token = page.get("nextCursor")
                    cursor = "&cursor=" + quote(token) if token else ""
                    require(bool(token) == (len(result)+len(rows) < len(expected)), "Invalid history cursor")
                else:
                    rows = read("videos/latest?limit=50" + cursor)
                    if rows:
                        cursor = "&afterId=" + str(rows[-1]["id"])
                require(len(rows) == min(step, len(expected)-len(result)), "Missing page entries")
                result.extend(row["id"] for row in rows)
                count += 1
                if count >= 5 and not full:
                    break
            require(result == expected[:len(result)], "Cursor order, gap or duplicate")
            return dict(pages=count, checked=len(result), expected=len(expected))

        outcome = {"latest": walk(False), "history": walk(True)}
        # An independent ranking oracle, including tied creation times and repeated scores.
        ids = sorted(range(1, size+1), key=lambda i: (
            -(3 + int(i % 7 == 0) + 3 * (int(i % 3 == 0) + int(i % 29 == 0))
              + 5 * (int(i % 8 == 0) + int(i % 17 == 0)) - 10 * int(i % 53 == 0)), i % 30, -i))
        ranking = []
        for page_no in range(5):
            page = read(f"videos/search?sort=rating&size=50&page={page_no}")
            require(page["total"] == size, "Wrong number of ranked videos")
            ranking.extend(v["id"] for v in page["items"])
        require(ranking == ids[:250], "Wrong rating order, duplicate or missing ranked video")
        outcome["rating"] = dict(pages=5, checked=250)
        for tag, mod in (("спорт", 0), ("тег_1%", 2)):
            page = read("videos/search?size=50&sort=latest&tag=" + quote(tag))
            tag_rows = read("videos/tag?limit=50&tag=" + quote(tag))
            expected = sorted(range(mod or 10, size+1, 10), key=lambda x: (x % 30, -x))
            want = expected[:50]
            exact = (page["total"] == len(expected) and [v["id"] for v in page["items"]] == want
                     and [v["id"] for v in tag_rows] == want)
            outcome[tag] = dict(exact=exact, found=page["total"], expected=len(expected))
        print("Pages and tags:", outcome, flush=True)
        return outcome

    def navigation(self, size):
        """Check user-facing cursors on the same fixture, independently of HTTP timings."""
        results = {}
        for section in ("favorites", "continue"):
            if section == "favorites":
                expected = list(range(size - size % 17, 0, -17))
            else:
                # The fixture ties last_opened_at every 40 ids. Completed and one-second
                # plays are excluded before the page limit is applied.
                expected = sorted((i for i in range(7, size+1, 7) if i % 5 and i % 13),
                                  key=lambda i: (i % 40, -i))
            cursor = ""
            received = []
            while True:
                status, _, page = self.request(f"videos/library/{section}?limit=100" + cursor)
                require(status == 200 and page["items"], f"Missing page in {section}")
                received.extend(item["id"] for item in page["items"])
                require(len(received) <= len(expected), f"Repeating cursor in {section}")
                if not page.get("nextCursor"):
                    break
                cursor = "&cursor=" + quote(page["nextCursor"])
            require(received == expected, f"Gap, duplicate or wrong order in {section}")
            results[section] = len(received)

        def recommend(params):
            res = self.client.post(self.base + "/api/videos/recommended/page",
                                   params=params, json={}, timeout=60)
            require(res.status_code == 200, f"Recommendation page HTTP {res.status_code}")
            return res.json()

        seen = set()
        token = None
        available = size - size//7
        for number in range(min(20, math.ceil(available/20))):
            params = {} if not number else {"sessionId": token, "page": number}
            page = recommend(params)
            ids = [row["id"] for row in page["items"]]
            require(len(ids) == min(20, available-len(seen)), "Short recommendation page")
            require(len(set(ids)) == len(ids) and not seen.intersection(ids), "Duplicate recommendation")
            require(all(i % 7 and 1 <= i <= size for i in ids), "Already viewed recommendation")
            seen.update(ids)
            require(page["hasMore"] == (len(seen) < available), "Incorrect end of recommendations")
            if number:
                require(page["sessionId"] == token, "Session changed")
            else:
                token = page["sessionId"]
            if number == 1:
                retry = recommend(params)
                require([row["id"] for row in retry["items"]] == ids, "Replay changed the page")
        results["unique_recommendations"] = len(seen)
        print("Additional cursor and replay checks:", results, flush=True)
        return results


def extract_plans(log):
    def node(plan):
        attrs = {k: plan[k] for k in ("Node Type", "Relation Name", "Index Name", "Actual Rows",
                 "Actual Loops", "Rows Removed by Filter", "Shared Hit Blocks", "Shared Read Blocks",
                 "Temp Written Blocks", "Sort Method", "Join Type") if k in plan}
        if plan.get("Plans"):
            attrs["children"] = [node(p) for p in plan["Plans"]]
        return attrs

    result = []
    for m in re.finditer(r"duration: ([\d.]+) ms\s+plan:\s*", log):
        try:
            plan, _ = json.JSONDecoder().raw_decode(log, m.end())
            result.append(dict(ms=float(m[1]), plan=node(plan["Plan"])))
        except (ValueError, KeyError):
            continue
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--sizes", type=int, nargs="+", default=[250, 10000, 100000])
    parser.add_argument("--requests", type=int, default=20)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--full-pages", action="store_true")
    parser.add_argument("--mixed", action="store_true", help="Also run the eight-client mix")
    parser.add_argument("--navigation-only", action="store_true",
                        help="Check all favorites, continue and up to 20 recommendation pages instead of timings")
    args = parser.parse_args()
    require(re.fullmatch(r"melltok-backend:[a-zA-Z0-9._-]+", args.image), "Use a tagged local backend")
    require(1 <= args.workers <= 8 and 1 <= args.requests <= 200, "Request limits exceeded")
    require(all(250 <= n <= 100000 for n in args.sizes), "Use 250 to 100,000 videos")
    require(not args.output.exists(), "Use a new report directory")
    args.output.mkdir(parents=True)
    for size in args.sizes:
        rig = Rig(args.image)
        with rig.run(size):
            report = dict(image=args.image, size=size, metrics={}, checks={})
            output = args.output / f"{size}.json"

            def save():
                output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

            report["version"] = rig.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
            report["views"] = int(rig.sql("SELECT count(*) FROM video_views"))
            if args.navigation_only:
                report["navigation"] = rig.navigation(size)
                save()
                continue
            for key in [*CASES, *(["mixed"] if args.mixed else [])]:
                measures, data = rig.measure(key, args.requests, args.workers)
                report["metrics"][key] = measures
                if key in ("stats", "categories"):
                    report["checks"][key] = data
                elif data and key in ("popular", "rating", "latest", "history"):
                    rows = data["items"] if isinstance(data, dict) else data
                    report["checks"][key] = [row["id"] for row in rows]
                save()
            report["plans"] = rig.plans()
            save()
            report["pages"] = rig.pages(size, args.full_pages)
            save()


if __name__ == "__main__":
    main()
