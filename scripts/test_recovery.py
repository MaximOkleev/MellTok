"""Verify recovery boundaries with disposable files, without connecting to Docker."""
from contextlib import closing, nullcontext, redirect_stdout
from io import BytesIO, StringIO
import importlib.util
import json
import os
from pathlib import Path
import sqlite3
import tarfile
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import recovery as r
import backup_plan
import maintenance as m
from datetime import datetime

spec = importlib.util.spec_from_file_location("check_media", Path(__file__).with_name("check-media.py"))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


class RecoveryTests(unittest.TestCase):
    def test_journal_preserves_failure_without_sensitive_message(self):
        @r.audited("backup")
        def fail():
            raise ValueError("private-path")
        with self.assertRaises(ValueError):
            fail()
        records = [path.read_text() for path in (self.root / ".operations").glob("*.json")]
        self.assertEqual({"started", "failed"}, {json.loads(row)["state"] for row in records})
        self.assertNotIn("private-path", "".join(records))

    def test_independent_plan_is_local_and_rejects_extra_or_corrupt_content(self):
        with patch.object(r, "BACKUPS", self.root):
            self.assertFalse(backup_plan.plan(self.source)["transferred"])
            with self.assertRaises(ValueError):
                backup_plan.plan(self.root)
            (self.source / r.ARCHIVE).write_bytes(b"changed")
            with self.assertRaises(ValueError):
                backup_plan.plan(self.source)
            (self.source / "extra").write_text("private")
            with self.assertRaisesRegex(ValueError, "Unexpected"):
                backup_plan.plan(self.source)

    def test_restore_failure_preserves_previous_backups_and_retries_same_snapshot(self):
        folder = self.root / "auto-20261228-100000-aaaaaaaa"
        folder.mkdir()
        with (patch.object(m, "REPORTS", self.root / "reports"), patch.object(r, "BACKUPS", self.root),
              patch.object(m, "journal", return_value="1"), patch.object(m.audit, "main", return_value=0),
              patch.object(r, "backup", return_value=folder) as backup, patch.object(r, "prune") as prune,
              patch.object(r, "restore", side_effect=[ValueError(), None]) as restore):
            self.assertEqual(1, m.tick("03:15", 14, True))
            prune.assert_not_called()
            self.assertEqual(0, m.tick("03:15", 14, True))
            backup.assert_called_once()
            prune.assert_called_once_with(14)
            self.assertEqual(2, restore.call_count)

    def test_verified_run_without_rotation_keeps_previous_backups(self):
        folder = self.root / "manual-20261228-100000-aaaaaaaa"
        folder.mkdir()
        with (patch.object(m, "REPORTS", self.root / "reports"),
              patch.object(m, "journal", return_value="1"), patch.object(m.audit, "main", return_value=0),
              patch.object(r, "backup", return_value=folder) as backup, patch.object(r, "prune") as prune,
              patch.object(r, "restore", side_effect=[ValueError(), None]) as restore):
            self.assertEqual(1, m.tick("03:15", 0, True))
            self.assertEqual(0, m.tick("03:15", 0, True))
            backup.assert_called_once_with(None, 0, defer_prune=True)
            self.assertEqual(2, restore.call_count)
            restore.assert_called_with(folder)
            prune.assert_not_called()
            self.assertTrue(m.read("backup")["success"])
            self.assertTrue(m.read("integrity")["success"])

    def test_ollama_starts_only_when_unavailable(self):
        with (patch.object(m, "ollama_ready", side_effect=[True, False, True]),
              patch.dict(os.environ, LOCALAPPDATA=str(self.root)), patch.object(m.time, "sleep"),
              patch.object(m.subprocess, "CREATE_NO_WINDOW", 0, create=True),
              patch.object(m.subprocess, "Popen") as start):
            m.ensure_ollama()
            start.assert_not_called()
            m.ensure_ollama()
            self.assertEqual("127.0.0.1:11434", start.call_args.kwargs["env"]["OLLAMA_HOST"])

    def test_scheduled_catch_up_retry_and_post_import_check(self):
        self.assertEqual("2026-12-27", m.cycle(datetime(2026, 12, 28, 3, 14), "03:15"))
        with patch.object(m, "REPORTS", self.root / "reports"), patch.object(m, "journal", return_value="1") as journal, \
                patch.object(m.audit, "main", return_value=0) as check, patch.object(r, "backup") as backup:
            backup.side_effect = FileNotFoundError("sensitive path")
            self.assertEqual(1, m.tick("03:15", 14))
            self.assertNotIn("sensitive", str(m.read("backup")))
            backup.side_effect = None
            self.assertEqual(0, m.tick("03:15", 14))
            self.assertTrue(m.read("backup")["success"])
            self.assertEqual(0, m.tick("03:15", 14))
            self.assertEqual(2, backup.call_count)
            self.assertEqual(1, check.call_count)
            journal.return_value = "2"
            previous = m.read("integrity")["success"]
            check.side_effect = lambda issues: issues.update(postgres_missing=1) or 1
            self.assertEqual(1, m.tick("03:15", 14))
            self.assertEqual(previous, m.read("integrity")["success"])
            self.assertIn("Нет видео из каталога — 1", m.read("integrity")["details"])

    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.enterContext(patch.object(r, "BACKUPS", self.root))
        self.source = self.root / "source"
        self.destination = self.root / "output"
        self.snapshot(self.source)

    def snapshot(self, folder):
        folder.mkdir()
        (folder / r.DUMP).write_bytes(b"PGDMPtest")
        (folder / r.ARCHIVE).write_bytes(b"dummy")
        hashes = {n: r.checksum(folder / n) for n in (r.DUMP, r.ARCHIVE)}
        (folder / "manifest.json").write_text(json.dumps({"format": "melltok-1", "sha256": hashes}))

    def journal(self):
        state = self.root / r.STATE
        state.parent.mkdir(parents=True)
        (self.root / r.MEDIA).mkdir(parents=True)
        with closing(sqlite3.connect(state)) as db:
            db.executescript("""
                CREATE TABLE import_lock(locked INTEGER);
                CREATE TABLE import_jobs(message_id INTEGER, status TEXT, file_name TEXT,
                                         file_hash TEXT, size_bytes INTEGER);
                CREATE TABLE imported_messages(message_id INTEGER, file_name TEXT);
                INSERT INTO imported_messages VALUES(1, 'tg_1.mp4');
            """)
            db.execute("INSERT INTO import_jobs VALUES(1,'READY','tg_1.mp4',?,5)", ("a"*64,))
            db.commit()
        return state

    def audit(self, videos=()):
        with patch.object(audit, "STATE", self.root / r.STATE), patch.object(audit, "MEDIA", self.root / r.MEDIA), \
                patch.object(audit, "postgres", return_value=videos), redirect_stdout(StringIO()):
            return audit.main()

    def test_readonly_wal_fallback_preserves_freshness_and_refuses_sidecar(self):
        state=self.journal()
        with closing(sqlite3.connect(state)) as db:
            db.execute("pragma journal_mode=WAL")
        class ReadonlyFailure:
            def execute(self,*args): raise sqlite3.OperationalError("unable to open database file")
            def close(self): pass
        with patch.object(r,"readonly",return_value=ReadonlyFailure()):
            with r.stable_readonly(state) as db:
                self.assertEqual(1,db.execute("select count(*) from import_jobs").fetchone()[0])
            wal=Path(str(state)+"-wal")
            wal.touch()
            with self.assertRaisesRegex(ValueError,"sidecar present"):
                with r.stable_readonly(state):
                    self.fail("WAL must not be ignored")
            wal.unlink()
            with self.assertRaisesRegex(ValueError,"SQLite changed during"):
                with r.stable_readonly(state):
                    os.utime(state,(1,1))

    def test_paused_queue_consistency_and_legacy_journal(self):
        state = self.journal()
        media = self.root / r.MEDIA
        self.assertEqual(1, r.check_state(state, [], media))
        with closing(sqlite3.connect(state)) as db:
            db.execute("INSERT INTO import_jobs VALUES(2,'PAUSED','tg_2.mp4',NULL,NULL)")
            db.commit()
            with self.assertRaisesRegex(ValueError, "pause queue"):
                r.check_state(state, [], media)
            db.executescript("""
                CREATE TABLE paused_imports(message_id INTEGER,required_bytes INTEGER,reason TEXT);
                INSERT INTO paused_imports VALUES(2,100,'quota');
            """)
            self.assertEqual(1, r.check_state(state, [], media))
            self.assertEqual(0, self.audit())
            db.execute("UPDATE paused_imports SET message_id=3")
            db.commit()
            with self.assertRaisesRegex(SystemExit, "pause queue"):
                self.audit()
            db.executescript("DELETE FROM paused_imports; UPDATE import_jobs SET status='FAILED' WHERE message_id=2;")
            self.assertEqual(1, self.audit())

    def test_absent_deleted_video_requires_valid_historical_receipt(self):
        state = self.journal()
        media = self.root / r.MEDIA
        self.assertEqual(0, self.audit())
        with closing(sqlite3.connect(state)) as db:
            for digest, size in (("bad", 5), ("a"*64, 0), ("a"*64, None)):
                db.execute("UPDATE import_jobs SET file_hash=?, size_bytes=?", (digest, size))
                db.commit()
                with self.assertRaisesRegex(ValueError, "does not match"):
                    r.check_state(state, [], media)
                self.assertEqual(1, self.audit())
            db.execute("UPDATE import_jobs SET size_bytes=5")
            db.commit()
        (media / "tg_1.mp4").write_bytes(b"still")
        # A leftover original in live storage must block the snapshot before pg_dump.
        with patch.object(r, "ROOT", self.root), patch.object(r, "catalog", return_value=[]), \
                patch.object(r, "query", return_value="15"), patch.object(r, "live") as live:
            with self.assertRaisesRegex(ValueError, "does not match"):
                r.snapshot(self.source)
            live.assert_not_called()
        self.assertEqual(1, self.audit())

    def test_missing_current_file_is_never_an_historical_receipt(self):
        state = self.journal()
        live = dict(message=1, name="tg_1.mp4", hash="a"*64, size=5, preview=None, sheet=None)
        # Any remaining catalog link vetoes historical classification.
        for field in ("message", "name", "hash"):
            altered = dict(live, message=2, name="tg_2.mp4", hash="b"*64)
            altered[field] = live[field]
            with self.assertRaisesRegex(ValueError, "does not match"):
                r.check_state(state, [altered], self.root / r.MEDIA)
        self.assertEqual(1, self.audit([dict(id=1, telegram_message_id=1, stored_file_name=live["name"],
            file_hash=live["hash"], size_bytes=5, preview_file_name=None, thumbnail_sheet_file_name=None)]))
        with patch.object(r, "private"), patch.object(r, "unpack"), \
                patch.object(r, "temporary_postgres", return_value=nullcontext("test")), \
                patch.object(r, "import_database"), patch.object(r, "query", return_value="15"), \
                patch.object(r, "catalog", return_value=[live]), patch.object(r, "check_state") as check:
            with self.assertRaisesRegex(ValueError, "Missing or damaged"):
                r.restore(self.source, self.destination)
            check.assert_not_called()
            self.assertFalse(self.destination.exists())

    def test_bad_input_never_creates_output_or_starts_database(self):
        with patch.object(r, "docker") as docker, patch.object(r, "unpack") as unpack:
            for name in (r.ARCHIVE, r.DUMP):
                path = self.source / name
                original = path.read_bytes()
                path.write_bytes(original + b"damage")
                with self.assertRaisesRegex(ValueError, "damaged"):
                    r.restore(self.source, self.destination)
                path.write_bytes(original)
            docker.assert_not_called()
            unpack.assert_not_called()
            self.assertFalse(self.destination.exists())

    def test_override_requires_its_own_digest(self):
        alternate = self.root / "v13.dump"
        alternate.write_bytes(b"PGDMPprevious")
        with self.assertRaises(ValueError):
            r.verify(self.source, alternate, "0" * 64)
        self.assertEqual(alternate, r.verify(self.source, alternate, r.checksum(alternate))[0])

    def test_legacy_checksums_relocated(self):
        (self.source / "manifest.json").unlink()
        (self.source / "database.sql").write_bytes(b"SELECT 1;")
        (self.source / "checksums.txt").write_text("".join(
            f"Algorithm : SHA256\nHash : {r.checksum(self.source / n)}\nPath : C:\\old\\{n}\n\n"
            for n in (r.ARCHIVE, "database.sql")), encoding="utf-8-sig")
        self.assertEqual("database.sql", r.verify(self.source)[0].name)

    def test_no_session_or_path_escape(self):
        path = self.source / r.ARCHIVE
        with tarfile.open(path, "w:gz") as archive:
            for name in ("telegram-importer/sessions/a.session", "../escaped"):
                item = tarfile.TarInfo(name)
                item.size = 1
                archive.addfile(item, BytesIO(b"x"))
        self.destination.mkdir()
        with self.assertRaisesRegex(ValueError, "Unsafe archive path"):
            r.unpack(path, self.destination)
        self.assertFalse(list(self.destination.iterdir()))
        self.assertFalse((self.root / "escaped").exists())

    def test_rotation_keeps_manual_archives_and_two_newest(self):
        with patch.object(r, "BACKUPS", self.root):
            for n in range(3):
                folder = self.root / f"auto-2020010{n+1}-000000-abc00000"
                self.snapshot(folder)
                os.utime(folder / "manifest.json", (1, 1))
            r.prune(14)
            self.assertTrue(self.source.exists())
            self.assertEqual(2, len(list(self.root.glob("auto-*"))))


if __name__ == "__main__":
    unittest.main()
