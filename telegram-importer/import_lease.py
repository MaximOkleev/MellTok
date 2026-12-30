"""One import at a time per SQLite journal, including blocking network work."""
from contextlib import closing, contextmanager
import sqlite3
import threading
import time
import uuid


class LeaseLost(RuntimeError):
    pass


def migrate(conn):
    # The old binary must be stopped before switching versions. Preserve
    # a pre-upgrade lock until its former two-hour timeout.
    with conn:
        conn.execute("BEGIN IMMEDIATE")
        names = {r[1] for r in conn.execute("PRAGMA table_info(import_lock)")}
        if "owner_token" not in names:
            conn.execute("ALTER TABLE import_lock ADD COLUMN owner_token TEXT")
        if "expires_at" not in names:
            conn.execute("ALTER TABLE import_lock ADD COLUMN expires_at REAL")
            conn.execute("""UPDATE import_lock SET expires_at=coalesce(locked_at,0)+7200
                            WHERE locked=1""")


def acquire(conn, ttl=90):
    if ttl <= 0:
        raise ValueError("Invalid import lease duration")
    token = uuid.uuid4().hex
    with conn:
        conn.execute("BEGIN IMMEDIATE")
        now = time.time()
        changed = conn.execute("""UPDATE import_lock SET locked=1, locked_at=?,
            owner_token=?, expires_at=? WHERE id=1 AND
            (locked=0 OR coalesce(expires_at,locked_at+7200,0)<=?)""",
            (now, token, now + ttl, now)).rowcount
    return ImportLease(conn, token, ttl) if changed == 1 else None


class ImportLease:
    def __init__(self, conn, token, ttl):
        self.conn, self.token, self.ttl = conn, token, ttl
        self.path = conn.execute("PRAGMA database_list").fetchone()[2]
        self.stop = threading.Event()
        self.lost = threading.Event()
        self.thread = threading.Thread(target=self._heartbeat, name="import-lease", daemon=True)

    def check(self):
        if self.lost.is_set() or not self.conn.execute(
            """SELECT 1 FROM import_lock WHERE id=1 AND locked=1 AND owner_token=?
               AND expires_at>?""", (self.token, time.time())).fetchone():
            self.lost.set()
            raise LeaseLost("Import lease lost")

    @contextmanager
    def writing(self):
        # Serialize the ownership check and short state transitions with takeover.
        with self.conn:
            self.conn.execute("BEGIN IMMEDIATE")
            self.check()
            yield

    def renew(self, db):
        with db:
            db.execute("BEGIN IMMEDIATE")
            now = time.time()
            updated = db.execute("""UPDATE import_lock SET locked_at=?, expires_at=?
                WHERE id=1 AND locked=1 AND owner_token=? AND expires_at>?""",
                (now, now+self.ttl, self.token, now)).rowcount
        if updated != 1:
            self.lost.set()
            raise LeaseLost("Import lease expired")

    def _heartbeat(self):
        try:
            with closing(sqlite3.connect(self.path, timeout=min(10, self.ttl/4))) as db:
                while not self.stop.wait(self.ttl / 4):
                    self.renew(db)
        except (LeaseLost, sqlite3.Error):
            self.lost.set()

    def release(self):
        self.stop.set()
        if self.thread.ident is not None:
            self.thread.join()
        with self.conn:
            return self.conn.execute("""UPDATE import_lock SET locked=0, locked_at=NULL,
                owner_token=NULL, expires_at=NULL WHERE id=1 AND owner_token=?""",
                (self.token,)).rowcount == 1

    def __enter__(self):
        try:
            self.thread.start()
        except BaseException:
            self.release()
            raise
        return self

    def __exit__(self, *exc):
        self.release()
