"""Offline owner-only provisioning on the Linux server. Never print credentials."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import secrets
import tempfile


def manage(directory, action, identity, destination):
    if os.name != "posix":
        raise SystemExit("Run on the private Linux administration host")
    if not re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", identity) or identity == "local":
        raise SystemExit("Invalid worker id")
    root = Path(__file__).resolve().parents[1]
    if directory.resolve().is_relative_to(root) or (destination and destination.resolve().is_relative_to(root)):
        raise SystemExit("Use private paths outside the checkout")
    directory.mkdir(mode=0o700, exist_ok=True)
    if directory.is_symlink() or directory.stat().st_uid != os.geteuid() or directory.stat().st_mode & 0o077:
        raise SystemExit("Registry directory must be private and owner-controlled")
    import fcntl
    with (directory / ".lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        registry = directory / "workers"
        lines = registry.read_text(encoding="ascii").splitlines() if registry.exists() else []
        kept = [line for line in lines if not line.startswith(identity + " ")]
        if action == "issue":
            if destination is None or destination.resolve().is_relative_to(directory.resolve()):
                raise SystemExit("Choose a new private token file outside the mounted registry")
            if len(kept) != len(lines):
                raise SystemExit("Revoke the previous token first")
            value = identity + "." + secrets.token_hex(32)
            kept.append(identity + " " + hashlib.sha256(value.encode("ascii")).hexdigest())
        elif destination or len(kept) == len(lines):
            raise SystemExit("Revoke requires an existing id and no token file")
        data = "".join(line + "\n" for line in kept)
        if len(data) > 8192:
            raise SystemExit("Registry full")
        with tempfile.NamedTemporaryFile(dir=directory, delete=False, mode="w", encoding="ascii") as tmp:
            tmp.write(data)
        try:
            if action == "issue":
                with destination.open("x", encoding="ascii") as token:
                    token.write(value)
            os.replace(tmp.name, registry)
        finally:
            Path(tmp.name).unlink(missing_ok=True)


if __name__ == "__main__":
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("action", choices=("issue", "revoke"))
    parser.add_argument("identity")
    parser.add_argument("--token-file", type=Path)
    args = parser.parse_args()
    manage(args.directory, args.action, args.identity, args.token_file)
