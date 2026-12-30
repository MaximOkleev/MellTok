"""Run the complete Gradle suite against a fresh loopback-only PostgreSQL."""
import os
from pathlib import Path
import secrets
import subprocess
import time

root = Path(__file__).resolve().parents[1]
password = secrets.token_hex(32)
name = "melltok-tests-" + secrets.token_hex(8)
subprocess.run(["docker", "run", "-d", "--rm", "--name", name, "-p", "127.0.0.1::5432",
                "-e", "POSTGRES_PASSWORD", "-e", "POSTGRES_INITDB_ARGS=--encoding=UTF8 --locale=C.UTF-8",
                "postgres:16.16-alpine"], check=True,
               env={**os.environ, "POSTGRES_PASSWORD": password}, stdout=subprocess.DEVNULL)
try:
    port = subprocess.check_output(["docker", "port", name, "5432/tcp"], text=True).strip().split(":")[-1]
    for _ in range(60):
        if not subprocess.run(["docker", "exec", name, "pg_isready", "-h", "127.0.0.1",
                               "-U", "postgres"], stdout=subprocess.DEVNULL).returncode:
            break
        time.sleep(1)
    else:
        raise RuntimeError("Test database did not start")
    env = dict(os.environ, SPRING_DATASOURCE_URL=f"jdbc:postgresql://127.0.0.1:{int(port)}/postgres",
               SPRING_DATASOURCE_USERNAME="postgres", SPRING_DATASOURCE_PASSWORD=password,
               MELLTOK_DISPOSABLE_POSTGRES="true",
               SPRING_FLYWAY_ENABLED="true", SPRING_JPA_HIBERNATE_DDL_AUTO="validate")
    wrapper = [str(root / "backend/gradlew.bat")] if os.name == "nt" else ["sh", "gradlew"]
    subprocess.run([*wrapper, "test", "--rerun", "--no-daemon"], cwd=root / "backend", env=env, check=True)
    subprocess.run(["docker", "exec", name, "psql", "-U", "postgres", "-Atc",
                    "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1"],
                   check=True)
finally:
    subprocess.run(["docker", "stop", name], check=True, stdout=subprocess.DEVNULL)
