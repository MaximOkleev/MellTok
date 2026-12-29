"""One local execution slot. Windows Job Object includes FFmpeg child processes."""
from contextlib import contextmanager
import os

from transport import WorkerError


@contextmanager
def execution_slot(directory):
    with (directory / "worker.lock").open("a+b") as lock:
        try:
            if os.name == "nt":
                import msvcrt
                lock.seek(0)
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            raise WorkerError("Обработчик уже запущен") from exc
        yield


def limit_windows():
    if os.name != "nt":
        return
    import ctypes as c
    from ctypes.wintypes import DWORD, HANDLE, BOOL

    class Basic(c.Structure):
        _fields_ = [("process_time", c.c_int64), ("job_time", c.c_int64), ("flags", DWORD),
                    ("min_ws", c.c_size_t), ("max_ws", c.c_size_t), ("active", DWORD),
                    ("affinity", c.c_size_t), ("priority", DWORD), ("scheduling", DWORD)]

    class Extended(c.Structure):
        _fields_ = [("basic", Basic), ("io", c.c_uint64 * 6), ("process_memory", c.c_size_t),
                    ("job_memory", c.c_size_t), ("peak_process", c.c_size_t), ("peak_job", c.c_size_t)]

    kernel = c.WinDLL("kernel32", use_last_error=True)
    create = kernel.CreateJobObjectW
    create.argtypes, create.restype = [c.c_void_p, c.c_wchar_p], HANDLE
    configure = kernel.SetInformationJobObject
    configure.argtypes, configure.restype = [HANDLE, c.c_int, c.c_void_p, DWORD], BOOL
    assign = kernel.AssignProcessToJobObject
    assign.argtypes, assign.restype = [HANDLE, HANDLE], BOOL
    # Keep this non-inheritable handle open until process exit, including forced termination.
    job = create(None, None)
    limits = Extended()
    limits.basic.flags = 0x2000 | 0x200  # KILL_ON_JOB_CLOSE | JOB_MEMORY
    limits.job_memory = 1024**3
    cpu = (DWORD * 2)(0x1 | 0x4, 5000)  # ENABLE | HARD_CAP, 50% of machine CPU
    if not (job and configure(job, 9, c.byref(limits), c.sizeof(limits))
            and configure(job, 15, c.byref(cpu), c.sizeof(cpu)) and assign(job, HANDLE(-1))):
        raise WorkerError("Windows не применила ограничения CPU и памяти")
