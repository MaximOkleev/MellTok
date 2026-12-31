"""Exercise two OS processes without importing Telethon or touching a real journal."""
from contextlib import closing
from multiprocessing import get_context
from pathlib import Path
import sqlite3
import sys
import tempfile
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import import_lease


def hold(path, ready):
    with closing(sqlite3.connect(path)) as db:
        with import_lease.acquire(db, 2):
            ready.set()
            time.sleep(60)  # Synchronous work must not stop heartbeat.


class ImportLeaseTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = str(Path(tmp.name) / "journal.db")
        self.db = sqlite3.connect(self.path)
        self.addCleanup(self.db.close)
        self.db.executescript("""
            CREATE TABLE import_lock(id INTEGER PRIMARY KEY, locked INTEGER, locked_at REAL);
            INSERT INTO import_lock VALUES(1,0,NULL);
        """)
        import_lease.migrate(self.db)
        import_lease.migrate(self.db)

    def test_old_finally_and_late_renewal(self):
        old = import_lease.acquire(self.db)
        with self.db:
            self.db.execute("UPDATE import_lock SET expires_at=0")
        with closing(sqlite3.connect(self.path)) as second:
            new = import_lease.acquire(second)
            self.assertIsNotNone(new)
            with self.assertRaises(import_lease.LeaseLost):
                old.renew(self.db)
            with self.assertRaises(import_lease.LeaseLost):
                with old.writing():
                    self.fail("stale writer")
            self.assertFalse(old.release())
            self.assertIsNone(import_lease.acquire(self.db))
            new.check()
            self.assertTrue(new.release())

    def test_existing_lock_and_read_only_recovery(self):
        with self.db:
            self.db.execute("UPDATE import_lock SET locked=1, locked_at=?, expires_at=NULL", (time.time(),))
        self.assertIsNone(import_lease.acquire(self.db))
        with self.db:
            self.db.execute("UPDATE import_lock SET locked_at=1")
        with closing(sqlite3.connect(Path(self.path).as_uri()+"?mode=ro", uri=True)) as reader:
            with import_lease.acquire(self.db):
                self.assertTrue(reader.execute("SELECT 1 FROM import_lock WHERE locked=1").fetchone())
            self.assertIsNone(reader.execute("SELECT 1 FROM import_lock WHERE locked=1").fetchone())

    def test_process_heartbeat_and_crash(self):
        mp = get_context("spawn")
        ready = mp.Event()
        child = mp.Process(target=hold, args=(self.path, ready))
        child.start()
        try:
            self.assertTrue(ready.wait(15))
            time.sleep(2.6)
            self.assertIsNone(import_lease.acquire(self.db))
        finally:
            child.kill()
            child.join(10)
        self.assertFalse(child.is_alive())
        with closing(sqlite3.connect(self.path)) as next_db:
            deadline = time.monotonic() + 6
            while time.monotonic() < deadline:
                lease = import_lease.acquire(next_db)
                if lease:
                    self.assertTrue(lease.release())
                    break
                time.sleep(0.1)
            else:
                self.fail("lease did not expire after process death")
