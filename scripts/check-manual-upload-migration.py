"""Rehearse V23->V33 and exercise the real admin upload screen on synthetic media."""
import hashlib
import os
from pathlib import Path
import secrets
import struct
import subprocess
import tempfile
from budget_lab import Lab, ROOT, IMPORTER, docker


def main():
    if not __debug__:
        raise RuntimeError("Run with assertions enabled")
    out = ROOT / "build" / ("queue-migration-" + secrets.token_hex(5))
    out.mkdir()
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as root:
        lab = Lab(Path(root), ROOT / "build/av39", out, reserve_host=True)
        lab.env.update(CLOUD_BACKEND_IMAGE="melltok-backend", CLOUD_WEB_IMAGE="mtq-web:verified")
        try:
            lab.start()
            assert lab.sql(b"select version from flyway_schema_history where success order by installed_rank desc limit 1") == b"23"
            clip = docker("run", "--rm", "--network", "none", "--pull", "never", IMPORTER,
                          "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=160x240:duration=2",
                          "-c:v", "libx264", "-threads", "1", "-movflags", "frag_keyframe+empty_moov",
                          "-f", "mp4", "pipe:1")
            name = "synthetic-legacy.mp4"
            docker("exec", "-i", lab.ids["backend"], "sh", "-ec", "cat > /videos/synthetic-legacy.mp4", input=clip)
            h = hashlib.sha256(clip).hexdigest()
            lab.sql(("insert into videos(stored_file_name,original_file_name,size_bytes,file_hash,duration_sec,caption,category,tags) values "
                     f"('{name}','{name}',{len(clip)},'{h}',2,'Synthetic legacy','Demo','test')").encode())
            assert lab.sql(b"select count(*) from videos") == b"1"
            print("Synthetic V23 restored", flush=True)
            lab.env.update(CLOUD_BACKEND_IMAGE="mtq-backend:verified")
            lab.compose("up", "--no-build", "--pull", "never", "-d", "--wait", "--wait-timeout", "210", "backend")
            lab.ids["backend"] = lab.compose("ps", "-q", "backend").decode().strip()
            assert lab.sql(b"select version from flyway_schema_history where success order by installed_rank desc limit 1") == b"33"
            assert lab.sql(b"select count(*) from videos where stored_file_name='synthetic-legacy.mp4'") == b"1"
            restored = docker("exec", lab.ids["backend"], "sha256sum", "/videos/synthetic-legacy.mp4").decode().split()[0]
            assert restored == h
            (out / "openapi.json").write_bytes(docker("exec", lab.ids["backend"], "wget", "-qO-", "http://127.0.0.1:8080/api-docs"))
            print("V23->V33, legacy row and bytes preserved", flush=True)
            # Nginx resolves its upstream when it starts; recreate it against the new backend.
            lab.compose("restart", "web")
            paths = []
            for n in range(2):
                path = Path(root) / f"ui-test-{n}.mp4"
                path.write_bytes(clip + struct.pack(">I4sI", 12, b"free", n))
                paths.append(str(path))
            env = dict(os.environ, MELLTOK_QA_ORIGIN=lab.origin, MELLTOK_QA_PASSWORD=lab.password)
            env["NODE_PATH"] = str(Path.home() / ".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules")
            result = subprocess.check_output(["node", str(ROOT / "scripts/check-manual-upload-ui.cjs"), *paths],
                                             cwd=ROOT, env=env, timeout=220)
            print(result.decode(), flush=True)
            assert lab.sql(b"select count(*) from videos where status='QUARANTINED'") == b"2"
            lab.save("result", {"migrationFrom": 23, "migrationTo": 33, "legacyPreserved": True,
                                "browser": result.decode().strip()})
        finally:
            lab.close()


if __name__ == "__main__":
    main()
