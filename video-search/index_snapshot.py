"""Export/validate/install a consistent V3 search index, never media or OCR/ASR."""
import argparse
from contextlib import closing
import json
import os
import re
import shutil
import sqlite3
import tempfile
from pathlib import Path

from index_format import META, fingerprint, prepare_index, validate_index
from indexer import Index, EXTENSIONS

MANIFEST_LIMIT = 32 * 1024**2


def catalog_rows(value):
    if not isinstance(value, list) or not 1 <= len(value) <= 100_000:
        raise ValueError("Expected bounded catalog array")
    ids, names = set(), set()
    for row in value:
        if not isinstance(row, dict) or set(row) != {"id", "name", "sha256", "sizeBytes"}:
            raise ValueError("Expected id, name, sha256, sizeBytes")
        video_id, name, digest, size = (row[k] for k in ("id", "name", "sha256", "sizeBytes"))
        if (type(video_id) is not int or video_id <= 0 or video_id in ids or not isinstance(name, str)
                or not 1 <= len(name) <= 255 or name.startswith(".") or name in names
                or "/" in name or "\\" in name or any(ord(c) < 32 or ord(c) == 127 for c in name)
                or Path(name).suffix.lower() not in EXTENSIONS
                or not isinstance(digest, str) or not re.fullmatch("[a-f0-9]{64}", digest)
                or type(size) is not int or size <= 0):
            raise ValueError("Invalid or duplicate catalog identity")
        ids.add(video_id)
        names.add(name)
    return sorted(value, key=lambda row: row["id"])


def read_json(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_size > MANIFEST_LIMIT:
        raise ValueError("Invalid manifest or catalog file")
    return json.loads(path.read_text(encoding="utf-8"))


def read_catalog(path):
    return catalog_rows(read_json(path))


def connect_ro(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError("Invalid database path")
    return sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True)


def validate_rows(db, rows, exact):
    validate_index(db)
    if db.execute("pragma quick_check").fetchone()[0] != "ok":
        raise ValueError("Index integrity check failed")
    if exact and db.execute("select count(*) from clips").fetchone()[0] != len(rows):
        raise ValueError("Unexpected rows in exported index")
    for row in rows:
        bound = db.execute("select media_sha256, media_size from clips where name=?", (row["name"],)).fetchone()
        if bound != (row["sha256"], row["sizeBytes"]) or Index._cached(db, row["name"]) is None:
            raise ValueError("Index incomplete, corrupt or incompatible with catalog")


def export(source, catalog, destination):
    rows = read_catalog(catalog)
    if destination.exists() or destination.is_symlink():
        raise FileExistsError("Choose a new snapshot directory")
    # SQLite backup keeps a coherent view even while the original index is being written.
    temporary = Path(tempfile.mkdtemp(prefix=".index-snapshot-", dir=destination.parent))
    try:
        frozen = temporary / "frozen.sqlite"
        with closing(connect_ro(source)) as src, closing(sqlite3.connect(frozen)) as copied:
            src.backup(copied)
            copied.execute("pragma journal_mode=DELETE")
        with closing(connect_ro(frozen)) as copied, closing(sqlite3.connect(temporary / "index.sqlite")) as out:
            validate_rows(copied, rows, exact=False)
            prepare_index(out)
            with out:
                for row in rows:
                    data = copied.execute("select name,stamp,vectors,ticks,uniform,media_sha256,media_size from clips where name=?",
                                          (row["name"],)).fetchone()
                    out.execute("insert into clips values (?,?,?,?,?,?,?)", data)
            validate_rows(out, rows, exact=True)
        frozen.unlink()
        digest, _ = fingerprint(temporary / "index.sqlite")
        (temporary / "manifest.json").write_text(json.dumps(
            {"format": META, "catalog": rows, "indexSha256": digest}, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8")
        if destination.exists() or destination.is_symlink():
            raise FileExistsError("Destination appeared")
        if {p.name for p in temporary.iterdir()} != {"manifest.json", "index.sqlite"}:
            raise ValueError("Unexpected snapshot files; refusing export")
        temporary.rename(destination)
    finally:
        # Only known files in our newly created temporary directory are removed.
        if temporary.exists() and temporary.resolve().parent == destination.parent.resolve():
            for name in ("frozen.sqlite", "frozen.sqlite-journal", "frozen.sqlite-wal", "frozen.sqlite-shm", "index.sqlite", "index.sqlite-journal", "index.sqlite-wal", "index.sqlite-shm", "manifest.json"):
                (temporary / name).unlink(missing_ok=True)
            temporary.rmdir()
    return len(rows)


def verify(snapshot, catalog):
    manifest = read_json(snapshot / "manifest.json")
    rows = read_catalog(catalog)
    if (not isinstance(manifest, dict) or set(manifest) != {"format", "catalog", "indexSha256"}
            or manifest["format"] != META or catalog_rows(manifest["catalog"]) != rows):
        raise ValueError("Snapshot model, schema or catalog differs")
    stored = snapshot / "index.sqlite"
    digest, _ = fingerprint(stored)
    if digest != manifest["indexSha256"]:
        raise ValueError("Snapshot checksum mismatch")
    with closing(connect_ro(stored)) as db:
        validate_rows(db, rows, exact=True)
    return rows


def install(snapshot, catalog, media_dir, destination):
    # The caller must stop the search service. Never replace an existing database or WAL.
    if any(p.exists() or p.is_symlink() for p in (destination, Path(str(destination)+"-wal"), Path(str(destination)+"-shm"))):
        raise FileExistsError("Destination index already exists; choose an empty target")
    expected_digest = read_json(snapshot / "manifest.json")["indexSha256"]
    rows = verify(snapshot, catalog)
    for row in rows:
        digest, info = fingerprint(media_dir / row["name"])
        if (digest, info.st_size) != (row["sha256"], row["sizeBytes"]):
            raise ValueError("Destination media differs from catalog")
    fd, temp_name = tempfile.mkstemp(prefix=".index-install-", dir=destination.parent)
    os.close(fd)
    temporary = Path(temp_name)
    try:
        shutil.copyfile(snapshot / "index.sqlite", temporary)
        digest, _ = fingerprint(temporary)
        if digest != expected_digest:
            raise ValueError("Snapshot changed")
        with closing(connect_ro(temporary)) as db:
            validate_rows(db, rows, exact=True)
        # Atomically publish without overwriting an existing path.
        os.link(temporary, destination)
    finally:
        temporary.unlink(missing_ok=True)
    return len(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    for cmd in ("export", "verify", "install"):
        p = sub.add_parser(cmd)
        p.add_argument("--catalog", type=Path, required=True)
        p.add_argument("--snapshot", type=Path, required=True)
        if cmd == "export":
            p.add_argument("--source", type=Path, required=True)
        if cmd == "install":
            p.add_argument("--media-dir", type=Path, required=True)
            p.add_argument("--destination", type=Path, required=True)
    args = parser.parse_args()
    if args.command == "export":
        count = export(args.source, args.catalog, args.snapshot)
    elif args.command == "install":
        count = install(args.snapshot, args.catalog, args.media_dir, args.destination)
    else:
        count = len(verify(args.snapshot, args.catalog))
    print(f"{args.command}: verified {count} media identities; no media/evidence transferred")


if __name__ == "__main__":
    main()
