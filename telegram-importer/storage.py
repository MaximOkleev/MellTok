"""Shared with Kotlin StorageCapacity. Data always counts; leases count unwritten bytes."""
import os
import hashlib
import re
import shutil
import stat
import time
import uuid
from contextlib import contextmanager

MARKER = re.compile(r"(\.[a-f0-9]{32}\.part)\.reserve-([0-9]+)")


class PublicationConflict(ValueError):
    pass


class StoragePaused(ValueError):
    def __init__(self, reason, required):
        self.reason = reason
        self.required = required
        super().__init__(f"storage {reason}: {required} bytes required")


@contextmanager
def locked(root):
    gate = root / ".melltok-capacity.lock"
    owner = gate / uuid.uuid4().hex
    deadline = time.monotonic() + 15
    while True:
        try:
            gate.mkdir()
            break
        except FileExistsError:
            try:
                cutoff = time.time() - 120
                if not gate.is_symlink() and gate.stat().st_mtime < cutoff:
                    for marker in gate.iterdir():
                        if marker.stat().st_mtime < cutoff:
                            marker.unlink()
                    gate.rmdir()
            except OSError:
                pass  # Another writer recovered the abandoned gate first.
            if time.monotonic() >= deadline:
                raise TimeoutError("Storage accounting busy, retry shortly")
            time.sleep(0.025)
    try:
        owner.touch(exist_ok=False)
        yield
    finally:
        owner.unlink(missing_ok=True)
        gate.rmdir()


def _snapshot(root, quota, floor):
    parts = {}
    leases = {}
    used = 0
    trash = root / ".trash"
    for folder in (root, trash):
        if folder.is_symlink() or not folder.is_dir():
            continue
        with os.scandir(folder) as entries:
            for entry in entries:
                try:
                    info = entry.stat(follow_symlinks=False)
                except FileNotFoundError:
                    continue  # Concurrent deletion of a duplicate or failed upload.
                if not stat.S_ISREG(info.st_mode):
                    continue
                marker = MARKER.fullmatch(entry.name)
                if marker:
                    if info.st_mtime < time.time() - 7200:
                        (folder / entry.name).unlink(missing_ok=True)
                    else:
                        leases[marker[1]] = int(marker[2])
                    continue
                used += info.st_size
                if entry.name.endswith(".part"):
                    parts[entry.name] = info.st_size
    reserved = sum(max(0, size - parts.get(name, 0)) for name, size in leases.items())
    free = shutil.disk_usage(root).free
    disk = free - floor
    quota_limited = quota > 0 and quota - used <= disk
    remaining = (quota - used if quota_limited else disk) - reserved
    return dict(usedBytes=used, reservedBytes=reserved, minFreeBytes=floor, freeBytes=free,
                availableBytes=max(remaining, 0)), remaining, "quota" if quota_limited else "disk_reserve"


def status(root, quota, floor, required=0):
    with locked(root):
        data, remaining, reason = _snapshot(root, quota, floor)
    return dict(**data, pauseReason=reason if remaining < max(1, required) else None)


class Lease:
    def __init__(self, root, size, quota, floor):
        self.path = root / f".{uuid.uuid4().hex}.part"
        self.marker = root / f"{self.path.name}.reserve-{size}"
        self.size, self.quota, self.floor = size, quota, floor

    def publish(self, target):
        with locked(self.path.parent):
            _, remaining, reason = _snapshot(self.path.parent, self.quota, self.floor)
            actual = self.path.stat().st_size
            if remaining < 0:
                raise StoragePaused(reason, actual)
            if actual > self.size:
                raise ValueError("download exceeds declared size")
            if not self.marker.exists():
                raise RuntimeError("Storage reservation expired")
            # A hard link creates the final name atomically, never replacing an
            # existing file. Both names are on the same media volume.
            try:
                os.link(self.path, target)
            except FileExistsError:
                def digest(path):
                    with path.open("rb") as stream:
                        return hashlib.file_digest(stream, "sha256").digest()
                if (not target.is_symlink() and target.is_file()
                        and target.stat().st_size == actual
                        and digest(target) == digest(self.path)):
                    self.path.unlink()
                    self.marker.unlink()
                    return False
                # Preserve both candidates for explicit operator reconciliation.
                conflict = self.path.with_name(".conflict-" + uuid.uuid4().hex)
                os.link(self.path, conflict)
                self.path.unlink()
                self.marker.unlink()
                raise PublicationConflict(f"Publication conflict for {target.name}; retained {conflict.name}")
            self.path.unlink()
            self.marker.unlink()
            return True


@contextmanager
def reserve(root, size, quota, floor):
    if size <= 0 or quota < 0 or floor < 0:
        raise ValueError("Invalid storage reservation")
    lease = Lease(root, size, quota, floor)
    with locked(root):
        _, remaining, reason = _snapshot(root, quota, floor)
        if remaining < size:
            raise StoragePaused(reason, size)
        lease.marker.touch(exist_ok=False)
    try:
        yield lease
    finally:
        if lease.marker.exists() or lease.path.exists():
            with locked(root):
                lease.path.unlink(missing_ok=True)
                lease.marker.unlink(missing_ok=True)


class DownloadSink:
    """Block oversized Telethon writes before data reaches the shared volume."""
    def __init__(self, lease, stream, check_owner=None):
        self.check_owner = check_owner
        self.lease = lease
        self.stream = stream
        self.touched = time.monotonic()

    def __fspath__(self):
        return os.fspath(self.lease.path)

    def write(self, data):
        if self.check_owner:
            self.check_owner()
        if self.stream.tell() + len(data) > self.lease.size:
            raise ValueError("download exceeds declared size")
        if time.monotonic() - self.touched >= 60:
            os.utime(self.lease.marker)
            self.touched = time.monotonic()
        return self.stream.write(data)

    def flush(self):
        self.stream.flush()

    def tell(self):
        return self.stream.tell()
