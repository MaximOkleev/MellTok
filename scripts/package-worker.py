"""Build a deterministic, source-only Windows worker kit and test the extracted copy."""
import hashlib
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
FILES = (
    "LICENSE",
    "ai-worker/worker.py", "ai-worker/local_model.py", "ai-worker/runtime_limits.py",
    "ai-worker/transport.py", "ai-worker/test_worker.py",
    "telegram-importer/topic_inference.py",
    "docs/worker_contract.py", "docs/worker.openapi.json", "docs/cloud-ai-windows.md",
    "docs/cloud-ai-worker.md",
)


def build():
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        for name in sorted(FILES):
            path = ROOT / name
            if path.is_symlink() or not path.resolve().is_relative_to(ROOT):
                raise ValueError(name)
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, path.read_text(encoding="utf-8").encode("utf-8"))
    return buffer.getvalue()


def smoke(data):
    with tempfile.TemporaryDirectory(prefix="MellTok kit ") as tmp:
        base = Path(tmp)
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            if sorted(archive.namelist()) != sorted(FILES) or archive.testzip() is not None:
                raise ValueError("Invalid archive")
            archive.extractall(base / "kit")
        env = {k: os.environ[k] for k in ("SystemRoot", "WINDIR") if k in os.environ}
        env.update(HOME=tmp, USERPROFILE=tmp, LOCALAPPDATA=tmp, TEMP=tmp, TMP=tmp, TMPDIR=tmp)
        python = [sys.executable, "-I", "-S", "-B", "-X", "utf8"]
        src = base / "kit/ai-worker"
        for args in ([str(src / "worker.py"), "--help"],
                     ["-m", "unittest", "discover", "-s", str(src), "-v"]):
            subprocess.run([*python, *args], env=env, cwd=base, check=True, timeout=90)


if __name__ == "__main__":
    data = build()
    smoke(data)
    output = ROOT / "build/MellTok-worker-windows.zip"
    output.parent.mkdir(exist_ok=True)
    output.write_bytes(data)
    digest = hashlib.sha256(data).hexdigest()
    output.with_suffix(".zip.sha256").write_text(f"{digest}  {output.name}\n", encoding="ascii", newline="\n")
    print(output.name, digest)
