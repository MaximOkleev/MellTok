"""Rehearse V21 -> V23 against a verified local copy. No host ports, network or live media."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess
import time

import recovery as r
from backup_plan import plan


def fingerprints(db):
    result = []
    for table in ("users", "videos", "video_progress", "video_collections", "collection_items", "user_preferences"):
        row = "to_jsonb(t)"
        if table == "users":
            row += " - 'mfa_secret' - 'mfa_recovery' - 'mfa_step'"
        result.append(r.query(f"""
            select count(*), md5(string_agg(digest, '' order by digest))
            from (select md5(({row})::text) as digest from {table} t) q
        """, db))
    return result


@r.audited("rehearse-v23")
def rehearse(folder):
    r.require(str(plan(folder)["schema"]) == "21", "Expected a V21 snapshot")
    password = secrets.token_hex(32)
    with r.temporary_postgres(password=password) as db:
        r.import_database(folder / r.DUMP, db)
        r.require(r.query(r.SCHEMA, db) == "21", "Unexpected schema")
        before = fingerprints(db)
        name = "melltok-rehearse-" + secrets.token_hex(8)
        env = dict(SPRING_DATASOURCE_PASSWORD=password, JWT_SECRET=secrets.token_hex(32),
                   IMPORT_TOKEN=secrets.token_hex(32), SPRING_DATASOURCE_USERNAME="postgres",
                   SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:5432/melltok",
                   AI_JOB_INITIAL_DELAY_MS="3600000", VIDEO_DIR="/tmp/videos")
        flags = [arg for key in env for arg in ("-e", key)]
        r.docker("run", "--pull=never", "--rm", "-d", "--network", "container:" + db,
                 "--name", name, "--read-only", "--tmpfs", "/tmp", "--cap-drop=ALL",
                 "--log-driver=none", *flags, "melltok-backend:verify",
                 env={**os.environ, **env}, stdout=subprocess.DEVNULL)
        try:
            for _ in range(90):
                if subprocess.run(["docker", "exec", name, "wget", "-qO-", "http://127.0.0.1:8080/actuator/health"],
                                  capture_output=True, timeout=10).returncode == 0:
                    break
                time.sleep(1)
            else:
                raise RuntimeError("Backend readiness failed")
            r.require(r.query(r.SCHEMA, db) == "23", "Flyway did not reach V23")
            r.require(r.query("select count(*) from users where mfa_secret is not null or "
                              "mfa_recovery is not null or mfa_step is not null", db) == "0", "Unexpected factor")
            r.require(r.query("select count(*) from account_audit", db) == "0", "Unexpected audit event")
            r.require(before == fingerprints(db), "Existing data changed")
            print("Flyway V21 to V23 verified. Six table fingerprints unchanged. No factors enrolled.")
        finally:
            subprocess.run(["docker", "stop", "-t", "5", name], capture_output=True, check=False)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    rehearse(parser.parse_args().folder)
