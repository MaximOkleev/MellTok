"""Y1 closed-access smoke. No external URL, real account, or live volume is accepted."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import tempfile

from budget_lab import Lab, ROOT, docker


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--av-database", type=Path, required=True)
    parser.add_argument("--schema-only", action="store_true", help="Export schema before regenerating web client")
    args = parser.parse_args()
    if not args.av_database.is_dir():
        parser.error("Prepared signature directory is required")
    out = ROOT / "build" / ("closed-access-" + secrets.token_hex(5))
    out.mkdir(parents=True)
    print(out, flush=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as tmp:
        lab = Lab(Path(tmp), args.av_database, out, reserve_host=True)
        lab.env.update(APP_CLOSED_ACCESS="true", CLOUD_BACKEND_IMAGE="melltok-backend:closed-access",
                       CLOUD_WEB_IMAGE="melltok-web:infra-spring4" if args.schema_only else "melltok-web:closed-access")
        try:
            lab.start()
            if args.schema_only:
                (out / "openapi.json").write_bytes(docker("exec", lab.ids["backend"], "wget", "-qO-",
                                                         "http://127.0.0.1:8080/api-docs"))
            else:
                lab.seed()
                subprocess.run(["node", str(ROOT / "scripts/check-closed-access.cjs"), lab.name],
                               input=json.dumps({"password": lab.password}).encode(), check=True, timeout=180, cwd=ROOT)
            lab.finish()
        finally:
            lab.close()
    print("PASS", out, flush=True)


if __name__ == "__main__":
    main()
