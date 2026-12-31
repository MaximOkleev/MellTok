"""Private worker transport. Direct connections, no HTTP proxy, redirects or cookies."""
import hashlib
import http.client
import json
import re
import ssl
import time
from datetime import datetime, timezone
from urllib.parse import urlsplit

from worker_contract import OPERATIONS


class WorkerError(Exception):
    """Only fixed, non-sensitive messages are shown to the operator."""


class Offline(WorkerError):
    pass


class InvalidMedia(WorkerError):
    pass


class Lost(WorkerError):
    pass


SKIPPED = object()
PAUSED = object()
MAX_BYTES = 500 * 1024**2
NETWORK = (OSError, http.client.HTTPException)


def download_budget_seconds(size):
    if type(size) is not int or not 0 < size <= MAX_BYTES:
        raise WorkerError("Недопустимый размер видео")
    # Match the server transfer budget, with a small client-side margin.
    speed = 512 * 1024
    return max(120, 30 + (size + speed - 1) // speed) + 15


def endpoint(url, local=False):
    parsed = urlsplit(url)
    loopback = parsed.hostname in ("127.0.0.1", "::1")
    if (parsed.username is not None or not parsed.hostname or parsed.query or parsed.fragment
            or parsed.path not in ("", "/") or "\\" in url
            or (local and not loopback)
            or not (parsed.scheme == "https" or (loopback and parsed.scheme == "http"))):
        raise WorkerError("Недопустимый адрес сервиса")
    return parsed


def connect(parsed, timeout):
    factory = http.client.HTTPSConnection if parsed.scheme == "https" else http.client.HTTPConnection
    return factory(parsed.hostname, parsed.port, timeout=timeout)


def read_json(response, limit=8192):
    raw = response.read(limit + 1)
    if len(raw) > limit:
        raise ValueError()
    data = json.loads(raw)
    if not isinstance(data, dict):
        raise ValueError()
    return data


def validate(job, prior=None):
    try:
        ticket = job["ticket"]
        expiry = datetime.fromisoformat(job["leaseUntil"].replace("Z", "+00:00"))
        if (set(ticket) != {"jobId", "videoId", "attempt", "sha256"}
                or not re.fullmatch(r"[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}", ticket["jobId"])
                or not re.fullmatch("[a-f0-9]{64}", ticket["sha256"])
                or any(type(ticket[k]) is not int or ticket[k] <= 0 for k in ("videoId", "attempt"))
                or type(job["sizeBytes"]) is not int or not 0 < job["sizeBytes"] <= MAX_BYTES
                or job["operation"] not in ("ANALYZE", "REPROCESS")
                or type(job.get("reviewRequired", False)) is not bool):
            raise ValueError()
        if prior and (any(job[k] != prior[k] for k in ("ticket", "operation", "sizeBytes"))
                      or job.get("reviewRequired", False) != prior.get("reviewRequired", False)):
            raise Lost("Назначение изменилось")
        seconds = (expiry - datetime.now(timezone.utc)).total_seconds()
        if seconds <= 0:
            raise Lost("Аренда истекла. Проверьте часы компьютера")
        return seconds
    except (ValueError, KeyError, TypeError, AttributeError) as exc:
        raise WorkerError("Некорректное назначение") from exc


class Client:
    def __init__(self, server, token, sleep=time.sleep):
        self.target = endpoint(server)
        self.token = token
        self.sleep = sleep

    def send(self, operation, payload, destination=None, size=0, *, model_available=None):
        headers = {"Content-Type": "application/json", "Authorization": "Worker " + self.token}
        if operation == "check" and model_available is not None:
            headers.update({"X-Worker-Version": "1.3.0", "X-Model-Available": str(model_available).lower()})
        for attempt in range(5):
            delay = 2 ** attempt
            connection = connect(self.target, 65 if destination else 10)
            try:
                connection.request("POST", OPERATIONS[operation][0], json.dumps(payload).encode(), headers)
                response = connection.getresponse()
                if response.status == 204 and operation == "claim":
                    if response.getheader("X-Worker-Paused") == "1":
                        return PAUSED
                    return SKIPPED if response.getheader("X-Worker-Skipped") == "1" else None
                if response.status == 409:
                    if operation in ("download", "complete") and response.getheader("X-Worker-Error") == "MEDIA_INVALID":
                        raise InvalidMedia("Сервер не подтвердил целостность видео")
                    raise Lost("Аренда или версия файла изменилась")
                if response.status == 429:
                    delay = min(60, max(delay, int(response.getheader("Retry-After", "10"))))
                elif response.status == 200:
                    if destination:
                        return self.download(response, destination, size, payload["sha256"])
                    return read_json(response)
                elif response.status < 500:
                    raise WorkerError(f"Сервер отклонил запрос (HTTP {response.status})")
            except ssl.SSLCertVerificationError as exc:
                raise WorkerError("Сертификат сервера не прошёл проверку") from exc
            except NETWORK as exc:
                if isinstance(exc, OSError) and exc.errno in (13, 28):
                    raise WorkerError("Нет доступа к временному файлу или закончилось место") from exc
            except ValueError as exc:
                raise WorkerError("Неверный ответ сервера") from exc
            finally:
                connection.close()
            if attempt < 4:
                self.sleep(delay)
        if operation == "download":
            raise Offline("Не удалось скачать видео: обрыв связи или превышение времени. Задание останется в очереди")
        raise Offline("Связь с сервером недоступна. Задание останется в очереди")

    @staticmethod
    def download(response, destination, size, checksum):
        if (response.getheader("X-Media-SHA256") != checksum
                or response.getheader("Content-Length") != str(size)
                or response.getheader("Content-Type", "").split(";")[0] != "application/octet-stream"):
            raise WorkerError("Неверные заголовки видео")
        digest = hashlib.sha256()
        deadline = time.monotonic() + download_budget_seconds(size)
        with destination.open("wb") as stream:
            remaining = size
            while remaining:
                chunk = response.read(min(remaining, 65536))
                if not chunk or time.monotonic() > deadline:
                    raise ConnectionError()
                remaining -= len(chunk)
                digest.update(chunk)
                stream.write(chunk)
        if digest.hexdigest() != checksum:
            raise InvalidMedia("Контрольная сумма видео не совпала")
