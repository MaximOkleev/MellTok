import json
import logging
import os
import sqlite3
import time
from pathlib import Path

from dotenv import load_dotenv
from telethon import TelegramClient

load_dotenv()


def env_int(name: str, default: int, minimum: int = 0) -> int:
    try:
        return max(minimum, int(os.getenv(name, str(default))))
    except ValueError as exc:
        raise RuntimeError(f"{name} must be an integer") from exc


API_ID = os.getenv("TELEGRAM_API_ID") or os.getenv("API_ID")
API_HASH = os.getenv("TELEGRAM_API_HASH") or os.getenv("API_HASH")
CHAT_ID = (os.getenv("TELEGRAM_CHAT") or os.getenv("CHAT_USERNAME_OR_ID") or "").strip()
BACKEND_URL = os.getenv("BACKEND_URL", "http://localhost:8080").rstrip("/")
IMPORT_TOKEN = os.getenv("IMPORT_TOKEN", "")
VIDEO_DIR = Path(os.getenv("VIDEO_DIR", "../storage/videos")).resolve()
SESSION_DIR = Path(os.getenv("SESSION_DIR", "sessions")).resolve()
DATA_DIR = Path(os.getenv("DATA_DIR", "data")).resolve()
IMPORT_LIMIT_PER_RUN = env_int("IMPORT_LIMIT_PER_RUN", 500, 1)
IMPORT_STOP_AFTER_IMPORTED_HITS = env_int("IMPORT_STOP_AFTER_IMPORTED_HITS", 80, 1)
MAX_VIDEO_SIZE_BYTES = env_int("MAX_VIDEO_SIZE_MB", 500, 1) * 1024 * 1024
MAX_STORAGE_BYTES = env_int("MAX_STORAGE_BYTES", 0, 0)
MIN_FREE_STORAGE_BYTES = env_int("MIN_FREE_STORAGE_BYTES", 0, 0)
AUTO_IMPORT_ENABLED = os.getenv("AUTO_IMPORT_ENABLED", "false").lower() in {"1", "true", "yes"}
AUTO_IMPORT_INTERVAL_SECONDS = env_int("AUTO_IMPORT_INTERVAL_SECONDS", 3600, 60)
OLLAMA_URL = os.getenv("OLLAMA_URL", "http://host.docker.internal:11434").rstrip("/")
OLLAMA_MODEL = os.getenv("OLLAMA_MODEL", "moondream")

VIDEO_DIR.mkdir(parents=True, exist_ok=True)
SESSION_DIR.mkdir(parents=True, exist_ok=True)
DATA_DIR.mkdir(parents=True, exist_ok=True)

session = SESSION_DIR / "melltok_session"
legacy_session = SESSION_DIR / "tgfeed_session"
# Reuse an existing authorization without moving a potentially open SQLite session.
if not session.with_suffix(".session").exists() and legacy_session.with_suffix(".session").exists():
    session = legacy_session
SESSION_PATH = str(session)
STATE_DB = DATA_DIR / "import_state.sqlite3"


class JsonFormatter(logging.Formatter):
    def format(self, record):
        payload = {
            "timestamp": self.formatTime(record, "%Y-%m-%dT%H:%M:%S%z"),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
        }
        for name in ("operation", "message_id", "duration_ms", "status"):
            value = getattr(record, name, None)
            if value is not None:
                payload[name] = value
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(payload, ensure_ascii=False)


handler = logging.StreamHandler()
handler.setFormatter(JsonFormatter())
logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"), handlers=[handler], force=True)
logger = logging.getLogger("melltok.importer")


def validate_config(require_telegram: bool = False):
    if len(IMPORT_TOKEN) < 24:
        raise RuntimeError("IMPORT_TOKEN must contain at least 24 characters")
    if require_telegram and (not API_ID or not API_HASH or not CHAT_ID):
        raise RuntimeError("TELEGRAM_API_ID, TELEGRAM_API_HASH and TELEGRAM_CHAT are required")


def require_api_credentials():
    validate_config(require_telegram=True)
    try:
        return int(API_ID), API_HASH
    except (TypeError, ValueError) as exc:
        raise RuntimeError("TELEGRAM_API_ID must be numeric") from exc


def chat_ref():
    value = CHAT_ID.strip()
    if not value:
        raise RuntimeError("TELEGRAM_CHAT is empty")
    return int(value) if value.lstrip("-").isdigit() else value.lstrip("@")


def source_message_url(message_id: int) -> str | None:
    chat = CHAT_ID.strip().lstrip("@")
    if not chat or chat.lstrip("-").isdigit():
        return None
    return f"https://t.me/{chat}/{message_id}"


def client() -> TelegramClient:
    api_id, api_hash = require_api_credentials()
    return TelegramClient(SESSION_PATH, api_id, api_hash)


def db():
    conn = sqlite3.connect(STATE_DB, timeout=30)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA busy_timeout=30000")
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS imported_messages (
            message_id INTEGER PRIMARY KEY,
            file_name TEXT NOT NULL,
            imported_at TEXT DEFAULT CURRENT_TIMESTAMP
        );
        CREATE TABLE IF NOT EXISTS import_jobs (
            message_id INTEGER PRIMARY KEY,
            status TEXT NOT NULL,
            file_name TEXT,
            file_hash TEXT,
            size_bytes INTEGER,
            attempts INTEGER NOT NULL DEFAULT 0,
            last_error TEXT,
            updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
        );
        CREATE INDEX IF NOT EXISTS idx_import_jobs_status ON import_jobs(status, updated_at);
        CREATE TABLE IF NOT EXISTS paused_imports (
            message_id INTEGER PRIMARY KEY,
            required_bytes INTEGER NOT NULL,
            reason TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS import_lock (
            id INTEGER PRIMARY KEY CHECK (id = 1),
            locked INTEGER NOT NULL DEFAULT 0,
            locked_at REAL
        );
        INSERT OR IGNORE INTO import_lock(id, locked) VALUES (1, 0);
        INSERT OR IGNORE INTO import_jobs(message_id, status, file_name, attempts)
            SELECT message_id, 'READY', file_name, 1 FROM imported_messages;
        """
    )
    conn.commit()
    return conn


def is_imported(conn, message_id: int) -> bool:
    row = conn.execute(
        "SELECT 1 FROM import_jobs WHERE message_id = ? AND status = 'READY'", (message_id,)
    ).fetchone()
    return row is not None


def begin_job(conn, message_id: int, file_name: str):
    conn.execute(
        """
        INSERT INTO import_jobs(message_id, status, file_name, attempts, updated_at)
        VALUES (?, 'DOWNLOADING', ?, 1, CURRENT_TIMESTAMP)
        ON CONFLICT(message_id) DO UPDATE SET
          status = 'DOWNLOADING', file_name = excluded.file_name,
          attempts = import_jobs.attempts + 1, last_error = NULL,
          updated_at = CURRENT_TIMESTAMP
        """,
        (message_id, file_name),
    )
    conn.commit()


def update_job(conn, message_id: int, status: str, **values):
    allowed = {"file_name", "file_hash", "size_bytes", "last_error"}
    fields = ["status = ?", "updated_at = CURRENT_TIMESTAMP"]
    params = [status]
    for name, value in values.items():
        if name in allowed:
            fields.append(f"{name} = ?")
            params.append(value)
    params.append(message_id)
    conn.execute(f"UPDATE import_jobs SET {', '.join(fields)} WHERE message_id = ?", params)
    if status != "PAUSED":
        conn.execute("DELETE FROM paused_imports WHERE message_id=?", (message_id,))
    if status == "READY":
        row = conn.execute("SELECT file_name FROM import_jobs WHERE message_id = ?", (message_id,)).fetchone()
        conn.execute(
            "INSERT OR REPLACE INTO imported_messages(message_id, file_name) VALUES (?, ?)",
            (message_id, row["file_name"]),
        )
    conn.commit()


def pause_job(conn, message_id, required, reason):
    conn.execute("INSERT OR REPLACE INTO paused_imports VALUES (?,?,?)", (message_id, required, reason))
    update_job(conn, message_id, "PAUSED", last_error=reason)


def paused_message_ids(conn, limit):
    return [int(row[0]) for row in conn.execute(
        "SELECT message_id FROM paused_imports ORDER BY message_id DESC LIMIT ?", (limit,))]


def paused_state(conn):
    return conn.execute(
        "SELECT count(*), coalesce((SELECT required_bytes FROM paused_imports "
        "ORDER BY message_id DESC LIMIT 1),0) FROM paused_imports").fetchone()


def failed_message_ids(conn, limit: int = 100) -> list[int]:
    rows = conn.execute(
        "SELECT message_id FROM import_jobs WHERE status = 'FAILED' ORDER BY updated_at LIMIT ?", (limit,)
    ).fetchall()
    return [int(row["message_id"]) for row in rows]


def acquire_import_lock(conn, timeout_seconds: int = 7200) -> bool:
    now = time.time()
    conn.execute("BEGIN IMMEDIATE")
    row = conn.execute("SELECT locked, locked_at FROM import_lock WHERE id = 1").fetchone()
    active = row["locked"] and row["locked_at"] and now - float(row["locked_at"]) < timeout_seconds
    if active:
        conn.rollback()
        return False
    conn.execute("UPDATE import_lock SET locked = 1, locked_at = ? WHERE id = 1", (now,))
    conn.commit()
    return True


def release_import_lock(conn):
    conn.execute("UPDATE import_lock SET locked = 0, locked_at = NULL WHERE id = 1")
    conn.commit()


def safe_file_name(message_id: int, original_name: str | None) -> str:
    extension = "mp4"
    if original_name and "." in original_name:
        candidate = original_name.rsplit(".", 1)[-1].lower()
        if candidate in {"mp4", "mov", "mkv", "webm", "avi", "m4v"}:
            extension = candidate
    return f"tg_{message_id}.{extension}"
