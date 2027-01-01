"""Y10 offline gate for cloud named volumes. Never starts services or changes routing."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from cloud_backup import Project, ROOT, require
import recovery

TABLES = ("flyway_schema_history", "users", "invitations", "videos", "video_views",
          "video_likes", "video_favorites", "video_collections", "collection_items",
          "video_progress", "user_preferences", "manual_uploads", "video_ai_jobs",
          "video_ai_job_items", "video_ai_queue_control")


def pin(archive, digest):
    side = archive.with_suffix(".gpg.json")
    require(archive.suffix == ".gpg" and side.is_file() and not side.is_symlink(),
            "Missing GPG checksum sidecar")
    require(json.loads(side.read_text(encoding="utf8"))["sha256"] == digest, "Pin mismatch")
    recovery.check_hash(archive, digest)


def fenced(project):
    for service in ("web", "backend", "telegram-importer", "video-search"):
        require(not project.cid(service, optional=True, running=True), "Live service: " + service)
    project.check_no_writers(project.volume("media_data"), project.volume("importer_data", optional=True))


def capture(project, schema):
    fenced(project)
    data = inventory(project.query, schema)
    fenced(project)
    return data


def tables_for(schema):
    require(str(schema).isdigit() and int(schema) in (30, 31, 32, 33), "Unsupported cutover schema")
    return (TABLES + (("video_user_revisions", "recommendation_pages") if int(schema) >= 31 else ())
            + (("telegram_media_receipts",) if int(schema) >= 32 else ()))


def inventory(query, schema):
    # UTC, stable row encoding and sorted hashes. Only aggregate counts/digests leave PostgreSQL.
    sql = ["begin isolation level repeatable read read only", "set local time zone 'UTC'",
           "set local search_path = pg_catalog, public", "set local statement_timeout = '120s'",
           recovery.SCHEMA, "select count(*) from flyway_schema_history where not success",
           "select count(*) from user_sessions",
           "select count(*) from pg_stat_activity where datname=current_database() "
           "and pid<>pg_backend_pid() and backend_type='client backend'"]
    tables = tables_for(schema)
    for table in tables:
        sql.append(f"""select count(*), encode(sha256(convert_to(
            coalesce(string_agg(h,'' order by h collate "C"),''),'UTF8')),'hex')
            from (select encode(sha256(convert_to(to_jsonb(t)::text,'UTF8')),'hex') h
                  from public.{table} t) s""")
    rows = query(";\n".join(sql + ["commit;"])).splitlines()
    require(len(rows) == 4 + len(tables) and rows[:2] == [schema, "0"], "Flyway mismatch")
    require(rows[3] == "0", "Other PostgreSQL clients connected")
    return dict(schema=schema, sessions=int(rows[2]), tables=dict(zip(tables, rows[4:], strict=True)))


def compare(source, target):
    require(source["source"] != source["target"] and source["source"] == target["source"]
            and source["target"] == target["target"], "Incorrect source or target")
    require(source["archive"] == target["archive"] and source["schema"] == target["schema"],
            "Archive or schema mismatch")
    require(target["sessions"] == 0, "Restored sessions present")
    tables = tables_for(source["schema"])
    require(set(source["tables"]) == set(target["tables"]) == set(tables), "Missing inventory table")
    for table in tables:
        left = source["tables"][table]
        require(re.fullmatch(r"[0-9]+\|[a-f0-9]{64}", left) and left == target["tables"][table],
                "Different table: " + table)


def record(path, data):
    with os.fdopen(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "w") as file:
        json.dump(data, file)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="stage", required=True)
    for stage in ("pin", "source", "target"):
        entry = sub.add_parser(stage)
        entry.add_argument("--sha256", required=True)
        entry.add_argument("--archive", required=True, type=Path)
        if stage != "pin":
            for name in ("source", "target", "schema", "confirm-frozen"):
                entry.add_argument("--" + name, required=True)
            for name in ("env-file", "receipt"):
                entry.add_argument("--" + name, required=True, type=Path)
            entry.add_argument("--compose-file", type=Path, action="append")
    args = parser.parse_args()
    pin(args.archive, args.sha256)
    if args.stage == "pin":
        print("PIN_MATCH_ONLY. Verify encrypted archive before restoring.")
        return
    require(args.source != args.target and args.confirm_frozen == args.source, "Confirm frozen source")
    project = Project(getattr(args, args.stage), args.env_file, args.compose_file or
                      [ROOT/"docker-compose.cloud.yml", ROOT/"docker-compose.cloud-budget.yml"])
    data = capture(project, args.schema)
    data.update(source=args.source, target=args.target, archive=args.sha256)
    if args.stage == "source":
        record(args.receipt, data)
        print("SOURCE_RECORDED. Keep both sites fenced.")
    else:
        require(args.receipt.is_file() and not args.receipt.is_symlink(), "Missing source receipt")
        compare(json.loads(args.receipt.read_text()), data)
        print("DATA_MATCH_ONLY. Keep ingress closed. Manual acceptance required.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as error:
        print("NO-GO:", str(error) if type(error) is ValueError else type(error).__name__, file=sys.stderr)
        sys.exit(1)
