"""Versioned format for CLIP frame vectors. No database or media secrets."""
import hashlib
import json
import sqlite3

from models import FILES

DIMENSION = 512
SCHEMA_VERSION = 3
MODEL_FINGERPRINT = hashlib.sha256(json.dumps(
    {name: digest for name, (_, digest) in FILES.items()},
    sort_keys=True, separators=(",", ":")).encode("ascii")).hexdigest()
META = {"schema": str(SCHEMA_VERSION), "model": MODEL_FINGERPRINT,
        "dimension": str(DIMENSION), "encoding": "float32-le", "frames": "uniform-and-scenes-v2"}


def prepare_index(conn):
    tables = {row[0] for row in conn.execute("select name from sqlite_master where type='table'")}
    if not tables:
        with conn:
            conn.execute("create table index_metadata(key text primary key, value text not null)")
            conn.executemany("insert into index_metadata values (?,?)", META.items())
            conn.execute("""create table clips(
                 name text primary key, stamp text not null, vectors blob not null, ticks blob not null,
                 uniform integer not null, media_sha256 text not null, media_size integer not null)""")
    else:
        validate_index(conn)


def validate_index(conn):
    try:
        objects = set(conn.execute("select type,name from sqlite_master where type in ('table','view','trigger') and name not like 'sqlite_%'"))
        metadata = dict(conn.execute("select key,value from index_metadata"))
        columns = {row[1] for row in conn.execute("pragma table_info(clips)")}
    except sqlite3.Error as exc:
        raise ValueError("Incompatible index format; build a separate v3 index") from exc
    if objects != {('table', 'index_metadata'), ('table', 'clips')} or metadata != META or columns != {"name", "stamp", "vectors", "ticks", "uniform", "media_sha256", "media_size"}:
        raise ValueError("Incompatible model or index schema; do not merge")


def identity(info):
    return info.st_size, info.st_mtime_ns, info.st_ctime_ns, info.st_ino


def fingerprint(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError("Invalid media")
    before = path.stat()
    with path.open("rb") as stream:
        result = hashlib.file_digest(stream, "sha256").hexdigest()
    after = path.stat()
    if path.is_symlink() or identity(before) != identity(after):
        raise ValueError("Media changed during hashing")
    return result, after
