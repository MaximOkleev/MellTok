# Build fix

This version fixes the backend Gradle build by adding `repositories { mavenCentral() }` to `backend/build.gradle.kts`.

Run from the project root:

```powershell
docker compose build backend --no-cache --progress=plain
docker compose up -d
```

If it still fails, run:

```powershell
docker compose build backend --no-cache --progress=plain *> build_backend.log
```

and inspect the first error above `BUILD FAILED`.
