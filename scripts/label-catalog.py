"""Apply reviewed local labels to an idle, unclassified MellTok catalog (V14+).

python scripts/label-catalog.py reviewed.json                    # read only
python scripts/label-catalog.py reviewed.json --apply --max-batches 1
python scripts/label-catalog.py --resume backups/labels-….json --apply
python scripts/label-catalog.py --rollback backups/labels-….json --apply

The immutable journal captures both states before the first transaction. Resume
and rollback infer progress from PostgreSQL, including after a lost COMMIT reply.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import secrets
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
BACKUPS = ROOT / "backups"
TOPICS = {"Мемы", "Люди", "Места", "Быт", "Еда", "Игры", "Животные", "Транспорт", "Спорт", "Музыка"}
FIELDS = ("category", "tags", "category_source", "tags_source", "ai_confidence", "ai_status", "ai_error", "updated_at")


def validate(records):
    if not isinstance(records, list) or not records:
        raise ValueError("Expected a non-empty array of reviewed labels")
    names, hashes = set(), set()
    for i, record in enumerate(records, 1):
        if not isinstance(record, dict) or set(record) != {"storedFileName", "fileHash", "category", "tags", "confidence"}:
            raise ValueError(f"Unexpected fields in record {i}")
        name, digest, category, tags, confidence = (record[k] for k in (
            "storedFileName", "fileHash", "category", "tags", "confidence"))
        if not (all(isinstance(v, str) for v in (name, digest, category, tags))
                and re.fullmatch(r"[a-zA-Z0-9_-]{1,240}\.(mp4|mov|mkv|avi|m4v|webm)", name, re.I)
                and re.fullmatch("[0-9a-f]{64}", digest)
                and category in TOPICS and type(confidence) in (float, int) and 0.45 <= confidence <= 1
                and 1 <= len(tags.split(", ")) <= 8
                and all(re.fullmatch(r"[\w-]+(?: [\w-]+)*", t) and len(t) <= 30 and t.lower() != "видео"
                        for t in tags.split(", "))):
            raise ValueError(f"Invalid or uncertain label in record {i}")
        if name in names or digest in hashes:
            raise ValueError(f"Duplicate file or hash in record {i}")
        names.add(name)
        hashes.add(digest)


def encode(rows):
    return json.dumps(rows, sort_keys=True, ensure_ascii=False, allow_nan=False).encode("utf-8")


def payload(rows):
    # Only hex digits enter the SQL string, even when reading an external file.
    return f"jsonb_array_elements(convert_from(decode('{encode(rows).hex()}', 'hex'), 'UTF8')::jsonb)"


def postgres(query, retries, *, write=False):
    sql = f"""
        BEGIN {'READ WRITE' if write else 'READ ONLY'};
        SET LOCAL TIME ZONE 'UTC';
        SET LOCAL lock_timeout = '2s';
        SET LOCAL statement_timeout = '20s';
        {query};
        COMMIT;
    """
    command = ["docker", "compose", "exec", "-T", "postgres", "sh", "-c",
               'exec psql -XqAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"']
    for attempt in range(retries + 1):
        try:
            output = subprocess.check_output(command, cwd=ROOT, input=sql.encode(), timeout=45)
            return [json.loads(line) for line in output.splitlines() if line.strip()]
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            if attempt == retries:
                raise
            time.sleep(min(2 ** attempt, 8))


IDLE = """
    v.status = 'ACTIVE' AND v.processing_status = 'READY'
    AND v.category_source IN ('AI','IMPORT') AND v.tags_source IN ('AI','IMPORT')
    AND NOT EXISTS (
        SELECT 1 FROM video_ai_jobs j
        WHERE j.status IN ('QUEUED','PROCESSING')
          AND v.id::text = ANY(string_to_array(j.video_ids, ','))
    )
"""
UNKNOWN = """
    v.ai_status IN ('PENDING','UNKNOWN','FAILED')
    AND coalesce(trim(v.category),'') IN ('','Другое')
    AND coalesce(lower(trim(v.tags)),'') IN ('','видео')
"""
# Bind rollback to an exact catalog row, including untouched fields such as views
# and caption, without writing the user's caption or Telegram source to the journal.
OTHER = "md5((to_jsonb(v) - ARRAY[" + ",".join(f"'{k}'" for k in FIELDS) + "]::text[])::text)"
METADATA = "jsonb_build_object(" + ",".join(f"'{k}', v.{k}" for k in FIELDS) + ")"


def snapshot(records, retries):
    return postgres(f"""
        SELECT jsonb_build_object(
            'id', v.id, 'version', v.xmin::text, 'other', {OTHER},
            'before', {METADATA},
            'after', jsonb_build_object(
                'category', r->>'category', 'category_source', 'AI',
                'tags', r->>'tags', 'tags_source', 'AI',
                'ai_status', 'READY', 'ai_error', NULL,
                'ai_confidence', (r->>'confidence')::double precision,
                'updated_at', clock_timestamp()))
        FROM {payload(records)} AS input(r)
        JOIN videos v ON v.file_hash = r->>'fileHash' AND v.stored_file_name = r->>'storedFileName'
        WHERE {IDLE} AND {UNKNOWN}
        ORDER BY v.id
    """, retries)


def compare_and_set(rows, rollback, retries, *, write=False):
    expected, target = ("after", "before") if rollback else ("before", "after")
    # Forward xmin also rejects a re-queued job or an edit even if the visible
    # values reverted. The exact after timestamp distinguishes this run on undo.
    guard = "v.ai_status = 'READY'" if rollback else f"v.xmin::text = r->>'version' AND {UNKNOWN}"
    condition = f"""
        v.id = (r->>'id')::bigint AND {IDLE} AND {guard}
        AND {OTHER} = r->>'other' AND {METADATA} = r->'{expected}'
    """
    source = f"{payload(rows)} AS input(r)"
    if not write:
        query = f"SELECT v.id FROM videos v, {source} WHERE {condition} ORDER BY v.id"
    else:
        assignments = ", ".join(f"{key} = next_row.{key}" for key in FIELDS)
        query = f"""
            UPDATE videos AS v SET {assignments}
            FROM {source} CROSS JOIN LATERAL jsonb_populate_record(NULL::videos, r->'{target}') AS next_row
            WHERE {condition}
            RETURNING v.id
        """
    return postgres(query, retries, write=write)


def save(rows):
    BACKUPS.mkdir(exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    path = BACKUPS / f"labels-{stamp}-{secrets.token_hex(4)}.json"
    with path.open("xb") as stream:
        stream.write(encode({"rows": rows, "sha256": hashlib.sha256(encode(rows)).hexdigest()}))
        stream.flush()
        os.fsync(stream.fileno())
    print(f"Journal: {path}", flush=True)


def load(path):
    if path.resolve().parent != BACKUPS.resolve() or not path.name.startswith("labels-"):
        raise ValueError("Expected a label journal in backups/")
    data = json.loads(path.read_text(encoding="utf-8"))
    if hashlib.sha256(encode(data["rows"])).hexdigest() != data["sha256"]:
        raise ValueError("Journal checksum mismatch")
    return data["rows"]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("input", nargs="?", type=Path)
    mode.add_argument("--resume", type=Path)
    mode.add_argument("--rollback", type=Path)
    parser.add_argument("--apply", action="store_true", help="Commit changes (default: dry-run)")
    parser.add_argument("--batch-size", type=int, default=5, choices=range(1, 6))
    parser.add_argument("--pause", type=float, default=1.0, help="Seconds between batches")
    parser.add_argument("--retries", type=int, default=2, choices=range(6))
    parser.add_argument("--max-batches", type=int)
    args = parser.parse_args()
    if not math.isfinite(args.pause) or args.pause < 0 or (args.max_batches is not None and args.max_batches < 1):
        parser.error("Expected non-negative pause and positive batch limit")
    rollback = bool(args.rollback)
    if args.input:
        records = json.loads(args.input.read_text(encoding="utf-8-sig"))
        validate(records)
        rows = snapshot(records, args.retries)
        total = len(records)
        if args.apply and rows:
            save(rows)
    else:
        rows = load(args.resume or args.rollback)
        total = len(rows)
        eligible = set(compare_and_set(rows, rollback, args.retries))
        rows = [r for r in rows if r["id"] in eligible]
    print(f"{'Rollback' if rollback else 'Label'}: eligible={len(rows)} skipped_or_done={total - len(rows)}")
    if not args.apply:
        print("Dry run. No updates.")
        return
    if args.max_batches:
        rows = rows[:args.max_batches * args.batch_size]
    for start in range(0, len(rows), args.batch_size):
        if start:
            time.sleep(args.pause)
        batch = rows[start:start + args.batch_size]
        changed = compare_and_set(batch, rollback, args.retries, write=True)
        print(f"Batch {start // args.batch_size + 1}: changed={len(changed)} skipped={len(batch)-len(changed)}", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as exc:
        raise SystemExit(f"Stopped: {exc}") from exc
