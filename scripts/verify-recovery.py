"""Exercise the backup and restore entry points with disposable data only."""
from contextlib import closing
from pathlib import Path
import sqlite3
import subprocess
import tarfile
from tempfile import TemporaryDirectory
from unittest.mock import patch

import recovery as r


def fixture(root, source):
    media = root / r.MEDIA / "tg_1.mp4"
    media.parent.mkdir(parents=True)
    media.write_bytes(b"synthetic media for checksum verification")
    digest, size = r.checksum(media), media.stat().st_size
    r.query(f"""
        CREATE TABLE flyway_schema_history(version text, success boolean, installed_rank int);
        INSERT INTO flyway_schema_history VALUES ('fixture', true, 1);
        CREATE TABLE user_sessions(id int);
        INSERT INTO user_sessions VALUES (1);
        CREATE TABLE videos(id int, stored_file_name text, file_hash text, size_bytes bigint,
           preview_file_name text, thumbnail_sheet_file_name text, telegram_message_id bigint, status text);
        INSERT INTO videos VALUES (1, 'tg_1.mp4', '{digest}', {size}, NULL, NULL, 1, 'ACTIVE');
    """, source)
    state = root / r.STATE
    state.parent.mkdir(parents=True)
    with closing(sqlite3.connect(state)) as db:
        db.executescript("""
            CREATE TABLE import_lock(locked INTEGER);
            CREATE TABLE import_jobs(message_id INTEGER, status TEXT, file_name TEXT,
                                     file_hash TEXT, size_bytes INTEGER);
            CREATE TABLE imported_messages(message_id INTEGER, file_name TEXT);
            INSERT INTO imported_messages VALUES(1, 'tg_1.mp4');
        """)
        db.execute("INSERT INTO import_jobs VALUES(1,'READY','tg_1.mp4',?,?)", (digest, size))
        db.commit()
    session = root / "telegram-importer/sessions/example.session"
    session.parent.mkdir()
    session.write_bytes(b"fixture only")


def rehearse(root):
    with r.temporary_postgres() as source:
        def isolated(command, **kwargs):
            return r.docker("exec", "-i", source, *command.split(), "-U", "postgres", "-d", "melltok", **kwargs)

        fixture(root, source)
        with patch.object(r, "live", isolated):
            folder = r.backup(None, 0)
        with tarfile.open(folder / r.ARCHIVE) as archive:
            r.require(sorted(archive.getnames()) == sorted([r.STATE.as_posix(), "storage/videos/tg_1.mp4"]),
                      "Unexpected backup contents")
        with (folder / r.DUMP).open("rb") as stream:
            listing = r.docker("exec", "-i", source, "pg_restore", "--list",
                               stdin=stream, stdout=subprocess.PIPE).stdout
        r.require(b"TABLE DATA public videos " in listing and b"TABLE DATA public user_sessions " not in listing,
                  "Expected catalog data without session records")
        r.require(r.query("SELECT count(*) FROM user_sessions", source) == "1", "Source changed")
    # restore() uses another temporary database and verifies the media hash and SQLite mapping.
    r.restore(folder)


if __name__ == "__main__":
    with TemporaryDirectory() as tmp:
        root = Path(tmp).resolve()
        with patch.object(r, "ROOT", root), patch.object(r, "BACKUPS", root / "backups"):
            rehearse(root)
