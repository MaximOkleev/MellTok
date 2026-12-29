"""Read-only MellTok consistency check. Run with PostgreSQL up and import idle."""
import hashlib
import json
import sqlite3
import subprocess
from collections import Counter
from contextlib import closing
from pathlib import Path
from recovery import CHILD_FLAGS, check_paused, historical_job

ROOT = Path(__file__).resolve().parents[1]
MEDIA = ROOT / "storage/videos"
STATE = ROOT / "telegram-importer/data/import_state.sqlite3"


def postgres():
    sql = """
    BEGIN READ ONLY;
    SELECT format(
      'SELECT json_build_object(''fk'', %L, ''violations'', count(*)) FROM %s t
       WHERE t.%I IS NOT NULL AND NOT EXISTS (SELECT FROM %s p WHERE p.%I=t.%I)',
      c.conname, c.conrelid::regclass, a.attname, c.confrelid::regclass,
      b.attname, a.attname)
    FROM pg_constraint c
    JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=c.conkey[1]
    JOIN pg_attribute b ON b.attrelid=c.confrelid AND b.attnum=c.confkey[1]
    WHERE c.contype='f' AND NOT c.convalidated AND cardinality(c.conkey)=1
      AND c.connamespace='public'::regnamespace
    \\gexec
    SELECT row_to_json(v) FROM (
      SELECT id, telegram_message_id, stored_file_name, file_hash, size_bytes,
             preview_file_name, thumbnail_sheet_file_name FROM videos WHERE status <> 'DELETED'
    ) v;
    COMMIT;
    """
    data = subprocess.check_output([
        "docker", "compose", "exec", "-T", "postgres", "sh", "-c",
        'exec psql -XqAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"',
    ], input=sql.encode(), cwd=ROOT, creationflags=CHILD_FLAGS)
    return [json.loads(line) for line in data.splitlines()]


def main(issues=None):
    with closing(sqlite3.connect(STATE.as_uri() + "?mode=ro", uri=True)) as db:
        db.row_factory = sqlite3.Row
        if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise SystemExit("SQLite integrity check failed")
        if db.execute("SELECT 1 FROM import_lock WHERE locked=1").fetchone():
            raise SystemExit("Import locked. Check again when idle.")
        jobs = db.execute("SELECT * FROM import_jobs").fetchall()
        messages = dict(db.execute("SELECT message_id, file_name FROM imported_messages"))
        try:
            paused = check_paused(db)
        except ValueError as exc:
            raise SystemExit(str(exc)) from exc

    records = postgres()
    videos = [r for r in records if "id" in r]
    checks = [r for r in records if "fk" in r]
    errors = Counter()
    errors["foreign_key_violations"] = sum(r["violations"] for r in checks)
    files = {p.name: p for p in MEDIA.iterdir() if p.is_file() and not p.is_symlink()}
    originals = {v["stored_file_name"] for v in videos}
    live_ids = {v["telegram_message_id"] for v in videos}
    live_hashes = {v["file_hash"] for v in videos}
    ready = {j["message_id"]: j for j in jobs if j["status"] == "READY"}
    imported = {j["file_name"] for j in ready.values()}
    hashes = {}
    for name, path in files.items():
        if name in originals or name in imported or path.suffix.lower() in {
            ".mp4", ".webm", ".mov", ".mkv", ".m4v", ".avi"
        }:
            with path.open("rb") as stream:
                hashes[name] = hashlib.file_digest(stream, "sha256").hexdigest()

    def verify(name, row, source):
        if name not in hashes:
            errors[source + "_missing"] += 1
        else:
            if hashes[name] != row["file_hash"]:
                errors[source + "_hash"] += 1
            if files[name].stat().st_size != row["size_bytes"]:
                errors[source + "_size"] += 1

    images = set()
    for video in videos:
        verify(video["stored_file_name"], video, "postgres")
        for field in ("preview_file_name", "thumbnail_sheet_file_name"):
            name = video[field]
            if name:
                images.add(name)
                if name not in files or not files[name].stat().st_size:
                    errors[field] += 1
        mid = video["telegram_message_id"]
        if mid is not None and (mid not in ready or ready[mid]["file_hash"] != video["file_hash"]
                                or ready[mid]["file_name"] != video["stored_file_name"]):
            errors["telegram_mapping"] += 1

    canonical = {hashes[n] for n in originals if n in hashes}
    historical = 0
    for mid, job in ready.items():
        if historical_job(MEDIA, mid, job["file_name"], job["file_hash"], job["size_bytes"],
                          messages, live_ids, originals, live_hashes):
            historical += 1
            continue
        verify(job["file_name"], job, "importer")
        if job["file_hash"] not in canonical:
            errors["job_without_catalog_hash"] += 1
        if messages.get(mid) != job["file_name"]:
            errors["message_filename"] += 1
    errors["messages_without_ready_job"] = len(messages.keys() - ready.keys())
    extra = hashes.keys() - originals
    copies = {n for n in extra if hashes[n] in canonical}
    copy_images = {f"{prefix}_{mid}.jpg" for mid, job in ready.items()
                   if job["file_name"] in copies for prefix in ("preview", "thumbs")}
    other_images = {n for n in files if n.lower().endswith(".jpg")} - images
    errors["uncatalogued_unique_files"] = len(extra - copies)
    print("PostgreSQL videos:", len(videos), "FK checks:", len(checks))
    print("Import jobs:", dict(Counter(j["status"] for j in jobs)))
    print("Video files:", len(hashes), "distinct hashes:", len(set(hashes.values())))
    print("Extra copies:", len(copies), "referenced by READY jobs:", len(copies & imported),
          "bytes:", sum(files[n].stat().st_size for n in copies))
    print("Catalog images:", len(images), "other JPEGs:", len(other_images),
          "matching duplicate jobs by name:", len(other_images & copy_images))
    incomplete = len(jobs) - len(ready) - paused
    errors["unfinished_jobs"] = incomplete
    errors["duplicate_files"] = len(copies)
    errors["orphan_images"] = len(other_images)
    if issues is not None:
        issues.update(+errors)
    print("Historical READY receipts:", historical, "paused jobs:", paused, "other non-ready jobs:", incomplete)
    print("Inconsistencies:", dict(+errors))
    return int(bool(+errors) or incomplete != 0)


if __name__ == "__main__":
    raise SystemExit(main())
