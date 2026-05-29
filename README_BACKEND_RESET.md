# TGFeed backend hard reset

Этот архив заменяет backend на чистую согласованную версию.

## Как применить

Из PowerShell:

```powershell
cd D:\TgFeed
docker compose down
Remove-Item -Recurse -Force .\backend
```

Потом распакуй папку `backend` из этого архива в `D:\TgFeed`.

Проверь:

```powershell
dir .\backend\src\main\kotlin\com\tgfeed\service
```

Там должен быть один актуальный `VideoService.kt`.

Дальше:

```powershell
docker compose build backend --no-cache --progress=plain
docker compose up -d --build
```

## Дефолтный логин

Если в `.env` не задано другое:

```text
admin / admin
```

Лучше прописать в `.env`:

```env
ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123
APP_BASE_URL=http://localhost:8080
VIDEO_DIR=/data/videos
IMPORTER_URL=http://telegram-importer:8090
```
