"""Render only synthetic Compose configurations. No daemon or real env file required."""
import argparse
import sys
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
LIMIT = 50_000_000_000 - 17 * 1024**3
RESERVE = 5 * 1024**3


def validate(config):
    for name in ("backend", "telegram-importer"):
        env = config["services"][name]["environment"]
        if (int(env["MAX_STORAGE_BYTES"]), int(env["MIN_FREE_STORAGE_BYTES"])) != (LIMIT, RESERVE):
            raise ValueError(f"{name}: storage budget mismatch")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stdin", action="store_true", help="Validate rendered JSON without printing configuration")
    if parser.parse_args().stdin:
        try:
            validate(json.load(sys.stdin))
        except (ValueError, KeyError, TypeError):
            parser.error("Invalid cloud budget, missing importer profile or unreadable configuration")
        print("PASS: fixed storage budget")
        return
    env = {k: v for k, v in os.environ.items() if k.upper() in
           ("PATH", "HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "SYSTEMROOT", "WINDIR", "PROGRAMFILES", "PROGRAMDATA", "TEMP", "TMP")}
    for key in ("POSTGRES_PASSWORD", "IMPORT_TOKEN", "JWT_SECRET"):
        env[key] = secrets.token_hex(32)
    with tempfile.TemporaryDirectory() as tmp:
        empty = Path(tmp)/"empty.env"
        empty.touch()
        for path, overrides in [(empty, {}), (ROOT/".env.example", {}), (ROOT/".env.cloud.example", {}),
                                (empty, dict(MAX_STORAGE_BYTES="0", MIN_FREE_STORAGE_BYTES="0")),
                                (empty, dict(MAX_STORAGE_BYTES="1234", MIN_FREE_STORAGE_BYTES="9876"))]:
            output = subprocess.check_output(["docker", "compose", "--env-file", str(path),
                "-p", "melltok-budget-check", "-f", "docker-compose.cloud.yml",
                "-f", "docker-compose.cloud-budget.yml", "--profile", "importer", "config", "--format", "json"],
                cwd=ROOT, env={**env, **overrides})
            validate(json.loads(output))
        print("PASS: 5 Compose configurations, two writers, quota and reserve")


if __name__ == "__main__":
    main()
