"""Manual MellTok worker. Run with python -I -B worker.py --help."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import threading
import tempfile

ROOT = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / folder) for folder in ("ai-worker", "docs", "telegram-importer")]

from local_model import Ollama
from runtime_limits import execution_slot, limit_windows
from transport import Client, InvalidMedia, Lost, Offline, PAUSED, SKIPPED, WorkerError, validate


class Lease:
    def __init__(self, client, job):
        self.client, self.job = client, job
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self.renew, daemon=True)
        self.error = None

    def renew(self):
        try:
            current = self.job
            while not self.stop.wait(min(30, validate(current, self.job) / 3)):
                current = self.client.send("heartbeat", self.job["ticket"])
        except WorkerError as exc:
            self.error = exc

    def check(self):
        if self.error:
            raise self.error

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *args):
        self.stop.set()
        self.thread.join(timeout=12)
        if self.thread.is_alive():
            raise Offline("Не удалось подтвердить аренду")
        self.check()


def process(client, model, job, path, *, anonymous=False, volume=None):
    validate(job)
    ticket = job["ticket"]
    if shutil.disk_usage(volume or path.parent).free < job["sizeBytes"] + 256 * 1024**2:
        raise WorkerError("Недостаточно места для временного видео")
    try:
        with Lease(client, job) as lease:
            client.send("download", ticket, path, job["sizeBytes"])
            lease.check()
            operation, payload = model.analyze(path, ticket)
            if operation == "complete" and job.get("reviewRequired", False):
                lease.check()
                payload["contentReview"] = model.review(path)
        # Reconfirm identity and version after sleep, network delays or long inference.
        validate(client.send("status", ticket), job)
        receipt = client.send(operation, payload)
        if receipt.get("status") not in ("APPLIED", "ALREADY_APPLIED"):
            raise WorkerError("Сервер не подтвердил результат")
        print("Результат:", payload.get("result") or payload["error"], flush=True)
        return "invalid" if payload.get("error") == "MEDIA_INVALID" else operation
    finally:
        if not anonymous:
            path.unlink(missing_ok=True)


def attempt(client, model, job, directory):
    try:
        # Linux uses an anonymous file; do not create an unused named directory
        # that would survive SIGKILL and could be owned by a different UID.
        if sys.platform == "linux" and Path("/proc/self/fd").is_dir():
            with tempfile.TemporaryFile() as temporary:
                path = Path(f"/proc/{os.getpid()}/fd/{temporary.fileno()}")
                return process(client, model, job, path, anonymous=True, volume=tempfile.gettempdir())
        with tempfile.TemporaryDirectory(prefix="attempt-", dir=directory) as work:
            return process(client, model, job, Path(work) / "current.part")
    except InvalidMedia as error:
        ticket = job["ticket"]
        validate(client.send("status", ticket), job)
        receipt = client.send("fail", {"ticket": ticket, "error": "MEDIA_INVALID"})
        if receipt.get("status") not in ("APPLIED", "ALREADY_APPLIED"):
            raise WorkerError("Сервер не подтвердил ошибку видео")
        print(error, flush=True)
        return "invalid"


def drain(client, model, directory, stopping):
    failed = False
    while not stopping.is_set() and not (directory / "stop").exists():
        job = client.send("claim", {})
        if job is None:
            print("Очередь пуста")
            break
        if job is PAUSED:
            print("Очередь на паузе. После возобновления запустите обработчик снова")
            break
        if job is SKIPPED:
            failed = True
            print("Сервер пропустил недоступное видео")
            continue
        print("Получено видео", flush=True)
        try:
            outcome = attempt(client, model, job, directory)
        except Lost as error:
            print(error, flush=True)
            failed = True
            continue
        if outcome == "invalid":
            failed = True
        if outcome == "fail":
            failed = True
            # A stopped Ollama instance must not exhaust retries for the rest of the queue.
            if not model.health()["available"]:
                client.send("check", {}, model_available=False)
                raise WorkerError("Локальная модель недоступна. Обработка остановлена")
    else:
        print("Обработка остановлена")
    return int(failed)


def configure(path):
    if path.resolve().is_relative_to(ROOT) or path.stat().st_size > 8192:
        raise WorkerError("Храните конфигурацию вне проекта")
    config = json.loads(path.read_text(encoding="utf-8-sig"))
    secret = Path(config["tokenFile"])
    if (not secret.is_absolute() or secret.resolve().is_relative_to(ROOT) or secret.stat().st_size > 160):
        raise WorkerError("Укажите полный путь к ключу вне проекта")
    token = secret.read_text(encoding="ascii").strip()
    if not re.fullmatch(r"[a-zA-Z0-9_-]{1,64}\.[0-9a-f]{64}", token) or token.split(".")[0] != config["workerId"]:
        raise WorkerError("Ключ не соответствует устройству")
    executable = Path(config["ffmpeg"])
    if not executable.is_absolute() or not executable.is_file():
        raise WorkerError("Укажите полный путь к FFmpeg")
    subprocess.run([str(executable), "-version"], timeout=10, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return (Client(config["server"], token),
            Ollama(config.get("ollama", "http://127.0.0.1:11434"), config.get("model", "moondream"), str(executable)))


def main():
    directory = Path(os.environ.get("LOCALAPPDATA", Path.home() / ".local/share")) / "MellTok" / "worker"
    parser = argparse.ArgumentParser(description="Локальный обработчик ИИ MellTok")
    parser.add_argument("command", choices=["check", "run", "stop"])
    parser.add_argument("--config", type=Path, default=directory / "config.json")
    args = parser.parse_args()
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    stop = directory / "stop"
    if args.command == "stop":
        stop.touch()
        print("Остановка после текущего видео")
        return 0
    limit_windows()
    with execution_slot(directory):
        stop.unlink(missing_ok=True)
        stopping = threading.Event()
        signal.signal(signal.SIGINT, lambda *_: stopping.set())
        client, model = configure(args.config)
        health = model.health()
        if client.send("check", {}, model_available=health["available"]).get("status") != "ONLINE":
            raise WorkerError("Сервер не подтвердил доступ")
        if not health["available"]:
            raise WorkerError(health["error"])
        print("Сервер, FFmpeg и локальная модель доступны", flush=True)
        return 0 if args.command == "check" else drain(client, model, directory, stopping)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except WorkerError as error:
        print(str(error), file=sys.stderr)
        sys.exit(2)
    except (OSError, ValueError, TypeError, KeyError, AttributeError, subprocess.SubprocessError):
        print("Проверьте конфигурацию, права доступа и FFmpeg", file=sys.stderr)
        sys.exit(2)
