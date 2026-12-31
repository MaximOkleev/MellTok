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
    parser.add_argument("--hardened", action="store_true", help="Apply the optional resource and filesystem restrictions")
    parser.add_argument("--av-database", type=Path, help="Prepared ClamAV signatures for hardened mode")
    parser.add_argument("--openapi", action="store_true", help="Save the disposable API schema under build/")
    parser.add_argument("--build", action="store_true", help="Build :verify images from source first")
    args = parser.parse_args()
    os.chdir(ROOT)
    for test in ("test_label_catalog.py", "test_recovery.py", "test_cloud_maintenance.py", "test_cloud_integrity.py"):
        subprocess.run([sys.executable, "-B", "scripts/" + test], check=True)
    if args.hardened and (args.av_database is None or not args.av_database.is_dir()):
        raise SystemExit("Hardened verification requires --av-database")
    if args.build:
        revision = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        for service in ("backend", "telegram-importer", "video-search"):
            subprocess.run(["docker", "build", "--label", f"org.opencontainers.image.revision={revision}",
                            "-t", f"melltok-{service}:verify", service], check=True)
        if args.hardened:
            subprocess.run(["docker", "build", "-f", "telegram-importer/Dockerfile.check", "-t",
                            "melltok-upload-check:verify", "telegram-importer"], check=True)
    for service, command in (
        ("telegram-importer", ["-m", "compileall", "-q", "."]),
        ("telegram-importer", ["-m", "unittest", "discover", "-s", "tests", "-v"]),
        ("video-search", ["-m", "unittest", "-v"]),
    ):
        subprocess.run(["docker", "run", "--rm", "--network", "none",
                        f"melltok-{service}:verify", "python", *command], check=True)

    project = "melltok_verify_" + secrets.token_hex(8)
    env = os.environ.copy()
    env["UPLOAD_CHECK_IMAGE"] = "melltok-upload-check:verify"
    if args.hardened:
        env["UPLOAD_AV_DATABASE_DIR"] = str(args.av_database.resolve())
    for key in ("POSTGRES_PASSWORD", "JWT_SECRET", "IMPORT_TOKEN", "ADMIN_PASSWORD"):
        env["SMOKE_" + key] = secrets.token_hex(32)

    def compose(*command, **kwargs):
        return subprocess.run(["docker", "compose", "-p", project, "-f", "docker-compose.smoke.yml",
                               "-f", "docker-compose.verify.yml",
                               *(["-f", "docker-compose.hardening.yml"] if args.hardened else []),
                               *command], env=env, check=True, **kwargs)

    try:
        compose("up", "-d", "--wait", "--no-build", "backend")
        if args.openapi:
            data = compose("exec", "-T", "backend", "wget", "-qO-", "http://127.0.0.1:8080/api-docs",
                           stdout=subprocess.PIPE).stdout
            (ROOT / "build").mkdir(exist_ok=True)
            (ROOT / "build/openapi-verify.json").write_bytes(data)
        for mode in ("import", "feed", "interests", "analytics", "sessions", "exposure", "capacity"):
            compose("run", "--rm", "--no-deps", "-T", "telegram-importer", "python", "-B", "-", mode,
                    *(["hardened"] if args.hardened else []),
                    input=(ROOT / "scripts/smoke-catalog.py").read_bytes())
            if mode == "exposure":
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input=b"""
                    DO $$ BEGIN
                      IF (SELECT count(*) FROM video_impressions WHERE algorithm_version='v19'
                          AND reason IS NOT NULL AND outcome='skip') <> 2
                      THEN RAISE EXCEPTION 'impression attribution failed'; END IF;
                    END $$;
                """ + (ROOT / "scripts/recommendation-stats.sql").read_bytes())
            if mode == "feed":
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input="""
                            UPDATE videos SET category='Мемы',
                              tags=(ARRAY['спорт','игры','еда','животные'])[1 + (id % 4)::int];
                        """.encode())
            if mode == "interests":
                # Two progress rows, two favorites and three events for one video.
                # Joining any of those before aggregation inflates the totals.
                compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1",
                        "-U", "melltok", "-d", "melltok", input="""
                            UPDATE videos SET tags='киберспорт' WHERE tags='спорт';
                            UPDATE videos SET category='Контроль', tags='игры, Спорт ,тег_1%',
                              views=1, likes=1, duration_sec=20 WHERE id=1;
                            INSERT INTO video_favorites(user_id,video_id)
                              SELECT id,1 FROM users WHERE username IN ('viewer','interests');
                            INSERT INTO video_likes(user_id,video_id)
                              SELECT id,1 FROM users WHERE username='viewer';
                            INSERT INTO video_views(user_id,video_id)
                              SELECT id,1 FROM users WHERE username='viewer';
                            INSERT INTO video_view_events(user_id,video_id,watched_at,suspicious)
                              SELECT u.id,1,now() - e.minutes * interval '1 minute',e.suspicious
                              FROM users u CROSS JOIN (VALUES (0,false),(10,false),(15,true)) e(minutes,suspicious)
                              WHERE u.username='viewer';
                            INSERT INTO video_progress(user_id,video_id,position_sec,max_position_sec,duration_sec,watched_sec)
                              SELECT id,1,12,12,20,case when username='viewer' then 4.0 end
                              FROM users WHERE username IN ('viewer','interests');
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
