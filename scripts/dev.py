"""Launch a separate development stack in a checkout, Codespace or extracted ZIP."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess


ROOT = Path(__file__).resolve().parents[1]
CONFIG = ROOT / ".env.dev"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("up", "down", "check"), nargs="?", default="up")
    parser.add_argument("--ai", action="store_true", help="also load the optional CLIP models")
    parser.add_argument("--no-build", action="store_true", help="reuse previously built development images")
    args = parser.parse_args()
    keys = ("DEV_DB_PASSWORD", "DEV_JWT_SECRET", "DEV_IMPORT_TOKEN", "DEV_ADMIN_PASSWORD")
    if not CONFIG.exists():
        with os.fdopen(os.open(CONFIG, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "w") as file:
            for name in keys:
                print(f"{name}={secrets.token_hex(32)}", file=file)
    env = os.environ.copy()
    for name in (*keys, "COMPOSE_PROFILES"):
        env.pop(name, None)
    cloud = env.get("CODESPACE_NAME")
    if cloud:
        domain = env["GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN"]
        origin = f"https://{cloud}-15173.{domain}"
    else:
        origin = "http://127.0.0.1:15173,http://localhost:15173"
    env.update(DEV_ORIGIN=origin, DEV_HTTPS=str(bool(cloud)).lower(),
               DEV_VISION_URL="http://video-search:8091" if args.ai else "")
    cmd = ["docker", "compose", "--env-file", str(CONFIG), "-p", "melltok-dev", "-f", "docker-compose.dev.yml"]
    if args.ai or args.action == "down":
        cmd.extend(["--profile", "ai"])
    if args.action == "check":
        cmd.extend(["config", "--quiet"])
    elif args.action == "down":
        cmd.append("down")  # Keep the development DB, media and model volumes.
    else:
        cmd.extend(["up", "-d", "--wait", "--no-build" if args.no_build else "--build"])
    subprocess.run(cmd, check=True, cwd=ROOT, env=env)
    if args.action == "up":
        print("MellTok", origin.split(",")[0])


if __name__ == "__main__":
    main()
