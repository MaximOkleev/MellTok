"""Synthetic Y10 rehearsal. No live project, credentials, data directory or URL arguments."""
import argparse
import json
from pathlib import Path
import runpy
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
from unittest.mock import patch
import os

import requests

import cloud_backup as b
from budget_lab import ROOT
from y9 import Viewer

fixture = runpy.run_path(str(ROOT / "scripts/verify-cloud-backup.py"))


def cli(lab, script, action, *options, reject=False):
    files = [ROOT/"docker-compose.cloud.yml", ROOT/"docker-compose.cloud-budget.yml", lab.base/"limits.json"]
    args = [sys.executable, "-B", str(ROOT/"scripts"/script), action, *options,
            "--env-file", lab.base/"empty.env"]
    for path in files:
        args += ["--compose-file", path]
    result = subprocess.run(args, env=lab.env, timeout=360, stderr=subprocess.PIPE if reject else None)
    if reject:
        b.require(b"NO-GO: Missing or damaged file" in result.stderr, "Wrong failure mode")
    b.require(result.returncode == (1 if reject else 0), "Unexpected status: " + action)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--av-database", type=Path, required=True)
    parser.add_argument("--gpg", default="gpg")
    parser.add_argument("--local", action="store_true")
    parser.add_argument("--backend-image", default="mt-y10-backend:test")
    parser.add_argument("--web-image", default="mt-y10-web:test")
    parser.add_argument("--scanner-image", default="mt-y10-check:test")
    parser.add_argument("--helper-image", default="mt-y10-helper:f127f16")
    args = parser.parse_args()
    b.require(args.av_database.is_dir() and __debug__, "Signatures and Python assertions required")
    start = time.monotonic()
    out = ROOT/"build"/("cutover-"+secrets.token_hex(5))
    out.mkdir(parents=True)
    print(out, flush=True)
    with tempfile.TemporaryDirectory(dir=ROOT/"build") as tmp:
        base = Path(tmp).resolve()
        source, target = [fixture["lab_at"](base/name, args.av_database, out/name, args)
                          for name in ("source", "target")]
        for lab in (source, target):
            lab.env["APP_CLOSED_ACCESS"] = "true"
        private, public, fingerprint = fixture["keypair"](base, args.gpg)
        snapshots, archives, transfer, work = [b.private_dir(base/p, create=True)
                                                for p in ("snapshots", "archives", "transfer", "work")]
        for folder in (snapshots, archives):
            (folder/".melltok-backup-target").write_text(source.name)
        try:
            source.start()
            source.compose("--profile", "importer", "create", "--no-build", "telegram-importer")
            with patch.dict(os.environ, source.env, clear=True):
                project = fixture["project_for"](source, args)
                fixture["fixture"](project)
                vid = int(project.query("select id from videos where telegram_message_id=101"))
                project.query(f"""insert into video_ai_jobs(id,status,video_ids,created_at,updated_at)
                    values ('00000000-0000-4000-8000-000000000001','QUEUED','{vid}',now(),now());
                    insert into video_ai_job_items(job_id,video_id,status)
                    values ('00000000-0000-4000-8000-000000000001',{vid},'PENDING');""")
            admin = Viewer(source)
            admin.call("/api/auth/login", dict(username="budget-admin", password=source.password))
            invitation = admin.call("/api/admin/invitations", {})["code"]
            member = dict(username="cutover-test", password=secrets.token_hex(16))
            client = requests.Session()
            client.trust_env = False
            client.headers["X-MellTok-Request"] = "1"

            def api(lab, method, path, **kwargs):
                return fixture["call"](client, lab.origin, method, path, **kwargs)

            api(source, "POST", "auth/register", json=dict(**member, invitation=invitation))
            for action in ("like", "favorite"):
                api(source, "POST", f"videos/{vid}/{action}")
            api(source, "POST", f"videos/{vid}/progress",
                json=dict(positionSec=1, durationSec=2, watchedSec=1))
            api(source, "POST", "me/collections", json=dict(name="Y10", videoId=vid))
            cli(source, "cloud_backup.py", "backup", "--project", source.name,
                "--state-dir", base/"src-state", "--snapshot-dir", snapshots, "--archive-dir", archives,
                "--gpg-home", public, "--recipient", fingerprint, "--gpg", args.gpg,
                "--helper-image", args.helper_image)
            archive, = archives.glob("*.gpg")
            digest = b.r.checksum(archive)
            moved = transfer/archive.name
            shutil.copyfile(archive.with_suffix(".gpg.json"), moved.with_suffix(".gpg.json"))
            moved.write_bytes(archive.read_bytes()[:-32])
            common = ["--source", source.name, "--target", target.name, "--schema", "30",
                      "--sha256", digest, "--confirm-frozen", source.name, "--receipt", work/"receipt.json"]
            cli(target, "cloud_cutover.py", "target", "--archive", moved, *common, reject=True)

            def read(lab):
                response = api(lab, "GET", f"videos/{vid}/file", headers={"Range": "bytes=0-63"})
                b.require(response.status_code == 206 and len(response.content) == 64, "Range failed")
                return response.content

            source.compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "210")
            original = read(source)
            print("NO-GO confirmed, source Range 206. Starting a new frozen window.", flush=True)
            # New final snapshot after the failed window, even if the old site only served reads.
            if args.local:
                source.compose("stop", "web", "backend")
                # Use the actual local snapshot writer, with its inputs confined to the synthetic lab.
                tree = b.private_dir(base/"local-tree", create=True)
                b.r.unpack(next(snapshots.glob("auto-*/files.tar.gz")), tree)
                local = b.private_dir(base/"local-copy", create=True)
                with patch.dict(os.environ, source.env, clear=True), patch.object(b.r, "ROOT", tree), \
                     patch.object(b.r, "query", lambda sql, container=None: project.query(sql)), \
                     patch.object(b.r, "live", project.pg):
                    b.r.snapshot(local)
                archive = archives/"local.gpg"
                subprocess.run([sys.executable, "-B", str(ROOT/"scripts/prepare_local_cutover.py"),
                                "--snapshot", local, "--work-dir", work, "--archive", archive,
                                "--gpg-home", public, "--gpg", args.gpg, "--recipient", fingerprint,
                                "--source", source.name, "--target", target.name, "--confirm-frozen", source.name,
                                "--receipt", work/"receipt.json"], check=True, timeout=360)
            else:
                prior = archive
                cli(source, "cloud_backup.py", "backup", "--project", source.name,
                    "--state-dir", base/"src-state", "--snapshot-dir", snapshots, "--archive-dir", archives,
                    "--gpg-home", public, "--recipient", fingerprint, "--gpg", args.gpg,
                    "--helper-image", args.helper_image)
                source.compose("stop", "web", "backend")
                archive, = [p for p in archives.glob("*.gpg") if p != prior]
                common[common.index("--sha256")+1] = b.r.checksum(archive)
                cli(source, "cloud_cutover.py", "source", "--archive", archive, *common)
            common[common.index("--sha256")+1] = b.r.checksum(archive)
            moved = Path(shutil.copy(archive, transfer))
            shutil.copy(archive.with_suffix(".gpg.json"), transfer)
            subprocess.run([sys.executable, "-B", str(ROOT/"scripts/cloud_cutover.py"), "pin",
                            "--archive", moved, "--sha256", b.r.checksum(archive)], check=True)
            source.compose("stop", "postgres")
            target.compose("--profile", "importer", "create", "--no-build")
            target.compose("up", "-d", "--no-build", "--wait", "postgres")
            cli(target, "cloud_backup.py", "restore-empty", moved, "--project", target.name,
                "--state-dir", base/"dst-state", "--work-dir", work, "--gpg-home", private,
                "--gpg", args.gpg, "--helper-image", args.helper_image)
            cli(target, "cloud_cutover.py", "target", "--archive", moved, *common)
            target.start()
            denied = Viewer(target).call("/api/videos/search?q=synthetic", denied=True)
            client.cookies.clear()
            api(target, "POST", "auth/login", json=member)
            b.require(read(target) == original, "Restored media differs")
            b.require(api(target, "GET", "me/collections").json(), "Collection missing")
            b.require(api(target, "GET", "videos/search?q=synthetic").json()["items"][0]["id"] == vid,
                      "Search mismatch")
            target.finish()
            result = dict(local=args.local, schema=30, badChecksum="NO-GO", oldRange=206, newRange=206, guest=denied,
                          seconds=round(time.monotonic()-start, 1), status="SYNTHETIC_ONLY")
            (out/"result.json").write_text(json.dumps(result))
            print(result, flush=True)
        finally:
            try:
                fixture["cleanup"](target)
            finally:
                fixture["cleanup"](source)


if __name__ == "__main__":
    main()
