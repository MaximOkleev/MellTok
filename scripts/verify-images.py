"""Verify Docker images against a disposable PostgreSQL project without host ports."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build", action="store_true", help="Build :verify images from source first")
    args = parser.parse_args()
    os.chdir(ROOT)
    for test in ("test_label_catalog.py", "test_recovery.py"):
        subprocess.run([sys.executable, "-B", "scripts/" + test], check=True)
    if args.build:
        revision = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        for service in ("backend", "telegram-importer", "video-search"):
            subprocess.run(["docker", "build", "--label", f"org.opencontainers.image.revision={revision}",
                            "-t", f"melltok-{service}:verify", service], check=True)
    for service, command in (
        ("telegram-importer", ["-m", "compileall", "-q", "."]),
        ("telegram-importer", ["-m", "unittest", "discover", "-s", "tests", "-v"]),
        ("video-search", ["-m", "unittest", "-v"]),
    ):
        subprocess.run(["docker", "run", "--rm", "--network", "none",
                        f"melltok-{service}:verify", "python", *command], check=True)

    project = "melltok_verify_" + secrets.token_hex(8)
    env = os.environ.copy()
    for key in ("POSTGRES_PASSWORD", "JWT_SECRET", "IMPORT_TOKEN", "ADMIN_PASSWORD"):
        env["SMOKE_" + key] = secrets.token_hex(32)

    def compose(*args, **kwargs):
        return subprocess.run(["docker", "compose", "-p", project, "-f", "docker-compose.smoke.yml",
                               "-f", "docker-compose.verify.yml", *args], env=env, check=True, **kwargs)

    try:
        compose("up", "-d", "--wait", "--no-build", "backend")
        for mode in ("import", "feed", "interests", "sessions", "capacity"):
            compose("run", "--rm", "--no-deps", "-T", "telegram-importer", "python", "-B", "-", mode,
                    input=(ROOT / "scripts/smoke-catalog.py").read_bytes())
            if mode == "feed":
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input="""
                            UPDATE videos SET category='Мемы',
                              tags=(ARRAY['спорт','игры','еда','животные'])[1 + (id % 4)::int];
                        """.encode())
            if mode == "import":
                sql = """
                    DO $$ BEGIN
                      IF (SELECT count(*) FROM videos) <> 1 OR
                         NOT EXISTS (SELECT FROM videos WHERE stored_file_name = 'tg_501.mp4')
                      THEN RAISE EXCEPTION 'expected one original'; END IF;
                    END $$;
                    INSERT INTO videos(stored_file_name, original_file_name, caption, category, tags,
                                       ai_confidence, duration_sec, status, processing_status)
                    SELECT 'clip'||n||'.mp4', 'clip'||n||'.mp4', 'Sample '||n, 'Другое', 'видео',
                           0.3, 8, 'ACTIVE', 'READY' FROM generate_series(1,249) n;
                """
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input=sql.encode())
    finally:
        compose("down", "-v")


if __name__ == "__main__":
    main()
