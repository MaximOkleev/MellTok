"""Y9 closed HTTP workload. Disposable Compose only. Run with Python 3.11+."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import json
import math
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import threading
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import build_opener, HTTPCookieProcessor, ProxyHandler, Request

from budget_lab import Lab, ROOT, docker

SEARCH = "/api/videos/search?"
FEED = "/api/videos/recommended/page?"


class Viewer:
    def __init__(self, lab):
        self.origin = lab.origin
        self.client = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))

    def call(self, path, body=None, denied=False):
        request = Request(self.origin + path, None if body is None else json.dumps(body).encode(),
                          {"X-MellTok-Request": "1", "Content-Type": "application/json"})
        try:
            with self.client.open(request, timeout=90) as response:
                assert not denied, "guest received protected content"
                return json.load(response)
        except HTTPError as exc:
            if denied and exc.code in (401, 403):
                return exc.code
            raise

    def search(self, page=0, size=20, q="стрим"):
        return self.call(SEARCH + urlencode(dict(q=q, category="", tag="", sort="relevance", page=page, size=size)))

    def feed(self, page=0, session=None):
        params = dict(page=page)
        if session:
            params["sessionId"] = session
        return self.call(FEED + urlencode(params), {})


def accounts(lab):
    admin = Viewer(lab)
    admin.call("/api/auth/login", dict(username="budget-admin", password=lab.password))
    code = admin.call("/api/admin/invitations", dict(maxUses=5))["code"]
    users = [Viewer(lab) for _ in range(5)]
    for i, user in enumerate(users):
        user.call("/api/auth/register", dict(username=f"viewer{i}", password=secrets.token_hex(14), invitation=code))
    return users


def seed(lab, previous, n):
    lab.sql(f"""
    INSERT INTO videos(stored_file_name, original_file_name, size_bytes, file_hash, duration_sec,
                       caption, category, tags, publication_rights, status, created_at)
    SELECT i||'.mp4', i||'.mp4', 1000, repeat(md5(i::text),2), 60,
           'Стрим '||i, 'topic'||(i%12), CASE WHEN i%100=0 THEN 'rare' ELSE 'group'||(i%17) END,
           'AUTHORIZED', CASE WHEN i%37=0 THEN 'QUARANTINED' ELSE 'ACTIVE' END,
           timestamp '2025-01-01' + (i/10)*interval '1 second'
    FROM generate_series({previous+1},{n}) i;
    ANALYZE videos;
    """.encode())
    assert int(lab.sql(b"select count(*) from videos;")) == n


def ids(page):
    return [v["id"] for v in page["items"]]


def check(lab, user, n):
    guest = Viewer(lab)
    denied = [guest.call(SEARCH+"q=rare", denied=True), guest.call(FEED+"page=0", {}, True),
              guest.call("/api/videos/1/file", denied=True)]
    expected = [i for i in range(n, 0, -1) if i % 37]
    first = user.search()
    assert first["searchCoverage"] == "METADATA" and first["total"] == len(expected), (first["total"], len(expected))
    assert ids(first) == ids(user.search()) == expected[:20]
    assert ids(user.search(1)) == expected[20:40]
    rare = user.search(q="rare")
    matches = [i for i in expected if i % 100 == 0]
    assert ids(rare) == matches[:20] and rare["total"] == len(matches)
    assert not ids(user.search(q="no_such_tag"))
    a = user.feed()
    b = user.feed(1, a["sessionId"])
    assert ids(b) == ids(user.feed(1, a["sessionId"]))
    assert len(set(ids(a)+ids(b))) == 40 and set(ids(a)+ids(b)) <= set(expected)
    lab.save(f"checks-{n}", dict(guest=denied, rare=len(matches), total=len(expected),
                                 feedCategories=len({v["category"] for v in a["items"]+b["items"]})))


def diagnose(lab, user, n):
    # auto_explain measures the actual Hibernate queries, including bind parameters.
    # No authentication requests or HTTP bodies are recorded here.
    postgres = lab.ids["postgres"]
    report = {}
    lab.sql(b"alter system set auto_explain.log_min_duration='0'; select pg_reload_conf();")
    time.sleep(1)
    try:
        for name, run in [("one", lambda: user.search(size=1)), ("twenty", user.search),
                          ("rare", lambda: user.search(q="rare")), ("feed", user.feed)]:
            lab.sql(b"select pg_stat_statements_reset();")
            run()
            rows = lab.sql(b"""select calls,round(total_exec_time::numeric,3),left(query,100)
                from pg_stat_statements where query ilike 'select %' and query not like '%pg_stat%'
                order by total_exec_time desc""").decode()
            report[name] = rows.splitlines()
    finally:
        lab.sql(b"alter system set auto_explain.log_min_duration='-1'; select pg_reload_conf();")
    lab.save(f"queries-{n}", report)
    time.sleep(1)
    logs = docker("logs", postgres, stderr=subprocess.STDOUT).decode(errors="replace")
    plans = [p for p in re.split(r"(?m)^\d{4}-\d\d-\d\d ", logs) if "Query Text: select " in p
             and " from videos " in p and "actual time=" in p]
    assert plans, "no EXPLAIN ANALYZE"
    (lab.out / f"plans-{n}.txt").write_text("\n".join(plans[lab.plan_count:]), encoding="utf-8")
    lab.plan_count = len(plans)

def phase(lab, users, n):
    count = len(users)
    rounds = math.ceil(20/count)
    barrier = threading.Barrier(count, timeout=100)
    samples = []

    def viewer(user):
        for i in range(rounds):
            for name, run in [("search", lambda: user.search(i % 2)), ("feed", user.feed)]:
                barrier.wait()
                start = time.perf_counter()
                error = None
                try:
                    page = run()
                    found = ids(page)
                    assert len(set(found)) == 20 and all(0 < k <= n and k % 37 for k in found)
                    if name == "search":
                        assert page["searchCoverage"] == "METADATA"
                except Exception as exc:
                    error = getattr(exc, "code", type(exc).__name__)
                samples.append((name, (time.perf_counter()-start)*1000, error))

    def resources(cid):
        return list(map(int, docker("exec", cid, "sh", "-ec",
            """cd /sys/fs/cgroup; awk '$1=="usage_usec"{print $2}' cpu.stat; cat memory.current""").split()))

    with ThreadPoolExecutor(4) as pool:
        def snapshot():
            return list(pool.map(resources, lab.ids.values()))
        before = snapshot()
        start = time.time()
        with ThreadPoolExecutor(count) as clients:
            list(clients.map(viewer, users))
        end = time.time()
        after = snapshot()
    cpu = sum(b[0]-a[0] for a,b in zip(before, after))/1e6/(end-start)
    peak = sum(max(a[1],b[1]) for a,b in zip(before,after))
    row = dict(n=n, viewers=count, seconds=round(end-start,2), cores=round(cpu,3),
               memoryMiB=round(peak/2**20), errors=sum(e is not None for _,_,e in samples))
    for label in ("search","feed"):
        values = sorted(ms for name,ms,e in samples if name == label and e is None)
        row[label] = [round(values[math.ceil(p*len(values))-1],1) for p in (.5,.95)] if values else []
    lab.save(f"phase-{n}-{count}", dict(summary=row, samples=samples, start=start, end=end))
    print(row, flush=True)
    assert not row["errors"], [e for _,_,e in samples if e is not None]
    return row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sizes", nargs="+", type=int, default=[1000,10000,100000])
    parser.add_argument("--backend", default="mt-y9-backend:f870a6d")
    args = parser.parse_args()
    if not __debug__ or sorted(set(args.sizes)) != args.sizes or not 1000 <= min(args.sizes) <= max(args.sizes) <= 100000:
        parser.error("Use increasing sizes from 1000 to 100000 and enable assertions")
    out = ROOT / "build" / ("y9-" + secrets.token_hex(5))
    out.mkdir(parents=True)
    print(out, flush=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as tmp:
        base = Path(tmp)
        av = ROOT / "build" / "av9"
        if not av.is_dir():
            parser.error("Prepare ClamAV signatures in build/av9 first")
        lab = Lab(base, av, out, reserve_host=True)
        lab.env.update(APP_CLOSED_ACCESS="true", CLOUD_BACKEND_IMAGE=args.backend,
                       CLOUD_WEB_IMAGE="mt-y9-web:f870a6d", CLOUD_UPLOAD_CHECK_IMAGE="mt-y9-check:f870a6d")
        config = base / "limits.json"
        overlay = json.loads(config.read_text())
        overlay["services"]["postgres"]["command"] = [
            "postgres", "-c", "shared_preload_libraries=pg_stat_statements,auto_explain",
            "-c", "auto_explain.log_analyze=on", "-c", "auto_explain.log_buffers=on",
            "-c", "auto_explain.log_parameter_max_length=0"]
        config.write_text(json.dumps(overlay))
        lab.plan_count = 0
        try:
            lab.start()
            lab.sql(b"create extension pg_stat_statements;")
            users = accounts(lab)
            previous = 0
            rows = []
            for n in args.sizes:
                seed(lab, previous, n)
                previous = n
                check(lab, users[0], n)
                diagnose(lab, users[0], n)
                for k in (1,3,5):
                    if k == 5:
                        time.sleep(61-time.time()%60)
                    rows.append(phase(lab, users[:k], n))
                    lab.save("results", rows)
                if n != args.sizes[-1]:
                    time.sleep(61-time.time()%60)
            lab.finish()
        finally:
            lab.close()


if __name__ == "__main__":
    main()
