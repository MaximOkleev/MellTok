"""Prepare a trusted, frozen V30 local backup for Y7 without touching a live project."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import tarfile

import cloud_backup as b
from cloud_cutover import inventory, record
import recovery as r


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("source", "target", "confirm-frozen", "recipient"):
        parser.add_argument("--"+name, required=True)
    for name in ("snapshot", "archive", "receipt", "work-dir", "gpg-home"):
        parser.add_argument("--"+name, required=True, type=Path)
    parser.add_argument("--gpg", default="gpg")
    args = parser.parse_args()
    b.require(args.confirm_frozen == args.source != args.target and
              all(re.fullmatch(r"[a-z0-9][a-z0-9_-]+", n) for n in (args.source, args.target)), "Confirm freeze")
    original = args.snapshot.absolute()
    b.exact_snapshot(original)
    meta = json.loads((original/"manifest.json").read_text(encoding="utf8"))
    b.require(set(meta) == {"format", "schema", "videos", "jobs", "utc", "sha256"} and meta["schema"] in ("30", "31", "32", "33"),
              "Expected an unmodified local V30, V31, V32 or V33 snapshot")
    side = args.archive.with_suffix(".gpg.json")
    b.require(args.archive.suffix == ".gpg" and not side.exists() and not side.is_symlink()
              and not args.archive.exists() and not args.archive.is_symlink()
              and not args.receipt.exists() and not args.receipt.is_symlink()
              and args.receipt.resolve() not in (side.resolve(), args.archive.resolve()),
              "Use new output paths")
    work = args.work_dir
    for path in (args.archive.parent, args.receipt.parent, work):
        b.require(not path.resolve().is_relative_to(original), "Never write inside the original")
    with tempfile.TemporaryDirectory(dir=b.private_dir(work)) as tmp:
        folder = b.private_dir(Path(tmp))
        for name in (r.ARCHIVE, r.DUMP):
            shutil.copyfile(original/name, folder/name)
        # The legacy unpacker skips old session files. Never transport those even encrypted.
        with tarfile.open(folder/r.ARCHIVE, "r|gz") as archive:
            for entry in archive:
                path = Path(entry.name)
                b.require(entry.isfile() and (path == r.STATE or path.parent == r.MEDIA),
                          "Unexpected member in local archive")
        # No pending media in the local format. Y7 rejects any discrepancy with the dump.
        meta.update(profile="cloud", source_project=args.source, pending=0)
        b.atomic_json(folder/"manifest.json", meta)
        b.restore_verify(folder)
        # Check the unmodified dump too. recovery.import_database clears sessions by design.
        with r.temporary_postgres() as database:
            with (folder/r.DUMP).open("rb") as stream:
                r.docker("exec", "-i", database, "pg_restore", "--single-transaction", "--no-owner",
                         "--no-privileges", "-U", "postgres", "-d", "melltok", stdin=stream, stderr=subprocess.PIPE)
            data = inventory(lambda sql: r.query(sql, database), meta["schema"])
            b.require(data["sessions"] == 0, "Session data in local dump")
        b.encrypt_snapshot(folder, args.archive, args.gpg, args.gpg_home, args.recipient)
        data.update(source=args.source, target=args.target, archive=r.checksum(args.archive))
        record(args.receipt, data)
    b.exact_snapshot(original)
    print("LOCAL_COPY_ONLY. Verify source freeze and compare destination before starting.")


if __name__ == "__main__":
    main()
