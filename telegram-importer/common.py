import os
import sqlite3
from pathlib import Path
from dotenv import load_dotenv
from telethon import TelegramClient

load_dotenv()

API_ID = os.getenv("API_ID")
API_HASH = os.getenv("API_HASH")
CHAT_ID = os.getenv("CHAT_USERNAME_OR_ID", "").strip()
BACKEND_URL = os.getenv("BACKEND_URL", "http://localhost:8080").rstrip("/")
IMPORT_TOKEN = os.getenv("IMPORT_TOKEN", "dev-import-token")
VIDEO_DIR = Path(os.getenv("VIDEO_DIR", "../storage/videos"))
SESSION_DIR = Path(os.getenv("SESSION_DIR", "sessions"))
DATA_DIR = Path(os.getenv("DATA_DIR", "data"))
IMPORT_LIMIT_PER_RUN = int(os.getenv("IMPORT_LIMIT_PER_RUN", "500"))
IMPORT_STOP_AFTER_IMPORTED_HITS = int(os.getenv("IMPORT_STOP_AFTER_IMPORTED_HITS", "80"))
OLLAMA_URL = os.getenv("OLLAMA_URL", "http://host.docker.internal:11434").rstrip("/")
OLLAMA_MODEL = os.getenv("OLLAMA_MODEL", "moondream")

VIDEO_DIR.mkdir(parents=True, exist_ok=True)
SESSION_DIR.mkdir(parents=True, exist_ok=True)
DATA_DIR.mkdir(parents=True, exist_ok=True)

SESSION_PATH = str(SESSION_DIR / "tgfeed_session")
STATE_DB = DATA_DIR / "import_state.sqlite3"


def require_api_credentials():
    if not API_ID or not API_HASH:
        raise RuntimeError("API_ID/API_HASH are empty. Fill .env or root .env first.")
    return int(API_ID), API_HASH


def chat_ref():
    """Telethon accepts private chat IDs as int, not as string usernames.
    Public usernames stay as strings like @channel_name.
    """
    value = CHAT_ID.strip()
    if not value:
        raise RuntimeError("CHAT_USERNAME_OR_ID/TG_CHAT_ID is empty. Run list_chats.py and fill .env.")
    if value.lstrip("-").isdigit():
        return int(value)
    return value


def client() -> TelegramClient:
    api_id, api_hash = require_api_credentials()
    return TelegramClient(SESSION_PATH, api_id, api_hash)


def db():
    conn = sqlite3.connect(STATE_DB)
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS imported_messages (
            message_id INTEGER PRIMARY KEY,
            file_name TEXT NOT NULL,
            imported_at TEXT DEFAULT CURRENT_TIMESTAMP
        )
        """
    )
    conn.commit()
    return conn


def is_imported(conn, message_id: int) -> bool:
    row = conn.execute("SELECT 1 FROM imported_messages WHERE message_id = ?", (message_id,)).fetchone()
    return row is not None


def mark_imported(conn, message_id: int, file_name: str):
    conn.execute(
        "INSERT OR IGNORE INTO imported_messages(message_id, file_name) VALUES (?, ?)",
        (message_id, file_name),
    )
    conn.commit()


def safe_file_name(message_id: int, original_name: str | None) -> str:
    ext = ".mp4"
    if original_name and "." in original_name:
        raw_ext = original_name.rsplit(".", 1)[-1].lower()
        if raw_ext in {"mp4", "mov", "mkv", "webm", "avi", "m4v"}:
            ext = f".{raw_ext}"
    return f"tg_{message_id}{ext}"
