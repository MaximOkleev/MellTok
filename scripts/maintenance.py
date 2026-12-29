"""One short Windows scheduler tick. No Docker socket or backup volume in the web app."""
import argparse
import os
import re
import time
import urllib.request
from contextlib import closing
from datetime import datetime, timedelta, timezone
import importlib.util
import json
from pathlib import Path
import subprocess
import sys

import recovery

spec = importlib.util.spec_from_file_location("check_media", Path(__file__).with_name("check-media.py"))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)
REPORTS = recovery.ROOT / "storage/maintenance"
ISSUES = {
    "foreign_key_violations": "Нарушены связи в базе",
    "postgres_missing": "Нет видео из каталога",
    "postgres_hash": "Изменилось содержимое видео",
    "postgres_size": "Размер расходится с каталогом",
    "importer_missing": "Нет файлов из журнала",
    "importer_hash": "Хеш расходится с журналом",
    "importer_size": "Размер расходится с журналом",
    "preview_file_name": "Нет обложек",
    "thumbnail_sheet_file_name": "Нет миниатюр",
    "telegram_mapping": "Сообщения не совпадают с каталогом",
    "job_without_catalog_hash": "Хеши отсутствуют в каталоге",
    "message_filename": "Имена файлов не совпадают",
    "messages_without_ready_job": "Сообщения без готовой записи",
    "uncatalogued_unique_files": "Видео вне каталога",
    "unfinished_jobs": "Незавершённые задания",
    "duplicate_files": "Лишние копии",
    "orphan_images": "Изображения вне каталога",
}


def read(name):
    path = REPORTS / (name + ".properties")
    if not path.exists():
        return {}
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf8").splitlines() if "=" in line)


def report(name, error="", details="", **extra):
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    state = dict(checked=now, success=read(name).get("success", "") if error else now,
                 error=error, details=details, **extra)
    temp = REPORTS / (name + ".tmp")
    temp.write_text("".join(f"{key}={value}\n" for key, value in state.items()), encoding="utf8")
    temp.replace(REPORTS / (name + ".properties"))
    log = REPORTS / "history.jsonl"
    if log.exists() and log.stat().st_size > 512000:
        log.replace(REPORTS / "previous.jsonl")
    with log.open("a", encoding="utf8") as stream:
        print(json.dumps(dict(task=name, **state), ensure_ascii=False), file=stream)


def cycle(now, at):
    start = datetime.combine(now.date(), datetime.strptime(at, "%H:%M").time())
    return (start if now >= start else start - timedelta(days=1)).date().isoformat()


def journal():
    with closing(recovery.readonly(recovery.ROOT / recovery.STATE)) as db:
        if db.execute("SELECT 1 FROM import_lock WHERE locked=1").fetchone():
            raise ValueError("Import is busy")
        return ",".join(map(str, db.execute(
            "SELECT count(*),max(updated_at),sum(attempts),sum(status='READY') FROM import_jobs"
        ).fetchone()))


def ollama_ready():
    try:
        # Never pass the local health check through a configured external proxy.
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open("http://127.0.0.1:11434/api/tags", timeout=2) as response:
            return isinstance(json.load(response).get("models"), list)
    except (OSError, ValueError, AttributeError):
        return False


def ensure_ollama():
    if ollama_ready():
        return
    binary = Path(os.environ["LOCALAPPDATA"]) / "Programs/Ollama/ollama.exe"
    process = subprocess.Popen([str(binary), "serve"], env={**os.environ, "OLLAMA_HOST": "127.0.0.1:11434"},
                               creationflags=subprocess.CREATE_NO_WINDOW, stdout=subprocess.DEVNULL,
                               stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL)
    for _ in range(15):
        time.sleep(1)
        if ollama_ready():
            return
        if process.poll() is not None:
            break
    raise RuntimeError("Ollama unavailable")


def verified_backup(day, retention):
    pending = read("restore")
    name = pending.get("snapshot", "")
    prefix = "auto" if retention else "manual"
    if (pending.get("cycle") == day and re.fullmatch(prefix + r"-\d{8}-\d{6}-[0-9a-f]{8}", name)
            and (recovery.BACKUPS / name).resolve().parent == recovery.BACKUPS.resolve()
            and (recovery.BACKUPS / name).is_dir()):
        folder = recovery.BACKUPS / name
    else:
        folder = recovery.backup(None, retention, defer_prune=True)
    try:
        recovery.restore(folder)
    except (Exception, SystemExit):
        report("restore", "Не удалось восстановить копию", cycle=day, snapshot=folder.name)
        raise
    report("restore", cycle=day, snapshot=folder.name)
    if retention:
        recovery.prune(retention)


def tick(at, retention, verify_restore=False, start_ollama=False):
    REPORTS.mkdir(parents=True, exist_ok=True)
    day = cycle(datetime.now(), at)
    failed = False
    if start_ollama:
        try:
            ensure_ollama()
            if read("ollama").get("cycle") != day:
                report("ollama", cycle=day)
        except Exception:
            report("ollama", "Локальный сервер Ollama недоступен")
            failed = True
    for name in ("backup", "integrity"):
        previous = read(name)
        try:
            if name == "backup":
                if previous.get("cycle") == day:
                    continue
                if verify_restore:
                    verified_backup(day, retention)
                else:
                    recovery.backup(None, retention)
                report(name, cycle=day, details="Восстановление проверено" if verify_restore else "")
            else:
                token = journal()
                if previous.get("cycle") == day and previous.get("journal") == token:
                    continue
                issues = {}
                result = audit.main(issues)
                if journal() != token:
                    raise ValueError("Import is busy")
                if result:
                    report(name, "Обнаружены расхождения", ", ".join(f"{ISSUES.get(k, k)} — {v}" for k, v in issues.items()))
                    failed = True
                else:
                    report(name, cycle=day, journal=token)
        except (Exception, SystemExit) as exc:
            # Do not publish raw process output, paths, credentials or filenames.
            if isinstance(exc, (subprocess.CalledProcessError, FileNotFoundError)):
                reason = "Проверьте Docker, PostgreSQL и доступность файлов"
            elif str(exc).startswith(("Import is busy", "Import locked")):
                reason = "Идёт импорт. Сверка и копирование повторятся автоматически"
            elif isinstance(exc, (ValueError, SystemExit)):
                reason = "Проверьте целостность файлов и журнала импорта"
            else:
                reason = "Проверьте свободное место и права доступа"
            report(name, reason)
            failed = True
    return int(failed)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--at", default="03:15")
    rotation = parser.add_mutually_exclusive_group()
    rotation.add_argument("--retention", type=int, default=14, choices=range(1, 3651), metavar="DAYS")
    rotation.add_argument("--keep-all", action="store_true", help="Run without rotating any backups")
    parser.add_argument("--verify-restore", action="store_true")
    parser.add_argument("--start-ollama", action="store_true")
    args = parser.parse_args()
    sys.exit(tick(args.at, 0 if args.keep_all else args.retention, args.verify_restore, args.start_ollama))
