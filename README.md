# TGFeed

TGFeed — это локальное веб-приложение для просмотра видео из Telegram-чата в формате короткой случайной ленты. Видео импортируются из выбранного Telegram-чата, сохраняются локально и отображаются в удобном интерфейсе через браузер.

Проект состоит из трёх основных частей:

* `backend` — Kotlin + Spring Boot API;
* `web` — React + Vite frontend;
* `telegram-importer` — Python-сервис для импорта видео из Telegram;
* `postgres` — база данных PostgreSQL;
* `docker-compose.yml` — запуск всех сервисов одной командой.

## Возможности

* Авторизация администратора.
* Импорт видео из одного Telegram-чата.
* Кнопка «Загрузить из Telegram» в интерфейсе.
* Случайная лента видео.
* Просмотр видео в браузере.
* Счётчик просмотров.
* Лайки.
* Запоминание лайков в браузере.
* Отображение длительности видео.
* Хранение видео локально.
* Запуск через Docker Compose.

## Стек технологий

### Backend

* Kotlin
* Spring Boot
* Spring Web
* Spring Data JPA
* PostgreSQL
* Gradle

### Frontend

* React
* TypeScript
* Vite
* Nginx

### Telegram Importer

* Python
* Flask
* Telethon
* SQLite для локального кэша импорта

### Инфраструктура

* Docker
* Docker Compose
* GitHub Actions для проверки сборки

## Структура проекта

```text
TgFeed/
│
├── backend/                 # Spring Boot backend
├── web/                     # React frontend
├── telegram-importer/       # Python Telegram importer
│
├── storage/
│   └── videos/              # локально скачанные видео
│
├── docker-compose.yml
├── .env.example
├── .gitignore
└── README.md
```

## Что не хранится в GitHub

В репозиторий нельзя загружать:

```text
.env
*.session
*.session-journal
*.session-wal
*.session-shm
storage/videos/*
telegram-importer/data/*
telegram-importer/sessions/*
node_modules
build
dist
.gradle
```

Причина: там могут быть секреты, Telegram-сессии, локальная база импортера, скачанные видео и тяжёлые временные файлы.

## Подготовка Telegram API

Для импорта видео нужен Telegram API ID и API HASH.

1. Перейдите на сайт Telegram API:

   ```text
   https://my.telegram.org
   ```

2. Войдите по номеру телефона.

3. Откройте:

   ```text
   API Development Tools
   ```

4. Создайте приложение.

5. Скопируйте:

   ```text
   api_id
   api_hash
   ```

Также нужен ID Telegram-чата, из которого будут импортироваться видео.

## Настройка проекта

Скопируйте `.env.example` в `.env`:

```powershell
copy .env.example .env
```

Откройте `.env`:

```powershell
notepad .env
```

Пример `.env`:

```env
API_ID=12345678
API_HASH=your_telegram_api_hash

TG_API_ID=12345678
TG_API_HASH=your_telegram_api_hash
TG_CHAT_ID=-1001234567890

ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123

IMPORT_TOKEN=change-this-import-token
JWT_SECRET=change-this-long-random-secret

POSTGRES_DB=tgfeed
POSTGRES_USER=tgfeed
POSTGRES_PASSWORD=tgfeed

IMPORTER_URL=http://telegram-importer:8090
BACKEND_URL=http://backend:8080

IMPORT_LIMIT_PER_RUN=20
IMPORT_STOP_AFTER_IMPORTED_HITS=5
```

Важно: реальные `API_ID`, `API_HASH`, `TG_CHAT_ID`, `JWT_SECRET`, `IMPORT_TOKEN` не нужно публиковать в GitHub.

## Запуск проекта

В корне проекта выполните:

```powershell
docker compose up -d --build
```

После запуска будут доступны сервисы:

```text
Frontend:          http://localhost:5173
Backend API:       http://localhost:8080
Telegram Importer: http://localhost:8090
PostgreSQL:        localhost:5432
```

## Первый вход в Telegram Importer

Перед импортом нужно один раз авторизоваться в Telegram:

```powershell
docker compose run --rm telegram-importer python login.py
```

Введите номер телефона в формате:

```text
+79991234567
```

Потом введите код из Telegram.

Проверить доступные чаты:

```powershell
docker compose run --rm telegram-importer python list_chats.py
```

## Вход в веб-приложение

Откройте:

```text
http://localhost:5173
```

Логин и пароль берутся из `.env`:

```env
ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123
```

По умолчанию:

```text
Логин: admin
Пароль: admin123
```

## Импорт видео

### Через интерфейс

1. Войдите в веб-приложение.
2. Нажмите кнопку:

   ```text
   Загрузить из Telegram
   ```
3. После завершения нажмите:

   ```text
   Обновить ленту
   ```

### Через PowerShell

Маленький тестовый импорт:

```powershell
Invoke-RestMethod -Method POST http://localhost:8090/import `
  -Headers @{"X-Import-Token"="change-this-import-token"} `
  -ContentType "application/json" `
  -Body '{"limit":5,"mode":"incremental"}'
```

Импорт побольше:

```powershell
Invoke-RestMethod -Method POST http://localhost:8090/import `
  -Headers @{"X-Import-Token"="change-this-import-token"} `
  -ContentType "application/json" `
  -Body '{"limit":100,"mode":"full"}'
```

Важно: `limit` — это количество последних сообщений Telegram-чата, а не количество видео. Если указать `limit: 100`, importer просмотрит 100 сообщений и скачает только те, где есть видео.

## Проверка логов

Логи backend:

```powershell
docker compose logs -f backend
```

Логи frontend/nginx:

```powershell
docker compose logs -f web
```

Логи importer:

```powershell
docker compose logs -f telegram-importer
```

Логи PostgreSQL:

```powershell
docker compose logs -f postgres
```

## Проверка, что importer работает

```powershell
Invoke-RestMethod http://localhost:8090/health
```

Ожидаемый ответ:

```text
status: ok
chatConfigured: True
```

## Если появилась ошибка database is locked

Ошибка:

```text
sqlite3.OperationalError: database is locked
```

Обычно означает, что запущено несколько импортов одновременно или старая Telegram-сессия ещё заблокирована.

Решение:

```powershell
docker compose restart telegram-importer
```

Если не помогло:

```powershell
docker compose stop telegram-importer
Remove-Item .\telegram-importer\sessions\*.session-journal -Force -ErrorAction SilentlyContinue
Remove-Item .\telegram-importer\sessions\*.session-wal -Force -ErrorAction SilentlyContinue
Remove-Item .\telegram-importer\sessions\*.session-shm -Force -ErrorAction SilentlyContinue
docker compose up -d telegram-importer
```

Не удаляйте сам `.session`, иначе придётся заново логиниться в Telegram.

## Если видео не появляются в ленте

Проверьте, что backend видит скачанные файлы:

```powershell
docker compose exec telegram-importer sh -c "ls -la /videos | head"
docker compose exec backend sh -c "ls -la /videos | head"
```

Если importer видит файлы, а backend нет, значит в `docker-compose.yml` неправильно настроен общий volume.

У backend и telegram-importer должен быть одинаковый volume:

```yaml
volumes:
  - ./storage/videos:/videos
```

## Очистка всех видео и импорт заново

Зайти в PostgreSQL:

```powershell
docker compose exec postgres psql -U tgfeed -d tgfeed
```

Очистить таблицы:

```sql
TRUNCATE TABLE video_views, videos RESTART IDENTITY CASCADE;
```

Выйти:

```sql
\q
```

Очистить файлы:

```powershell
Remove-Item .\storage\videos\* -Force
Remove-Item .\telegram-importer\data\* -Force
```

Перезапустить сервисы:

```powershell
docker compose restart backend telegram-importer
```

Запустить импорт заново:

```powershell
Invoke-RestMethod -Method POST http://localhost:8090/import `
  -Headers @{"X-Import-Token"="change-this-import-token"} `
  -ContentType "application/json" `
  -Body '{"limit":50,"mode":"full"}'
```

## GitHub Actions

Проект можно проверять через GitHub Actions. Пример workflow:

```yaml
name: Build TGFeed

on:
  push:
    branches: [ "main" ]
  pull_request:
    branches: [ "main" ]

jobs:
  backend:
    runs-on: ubuntu-latest
    defaults:
      run:
        working-directory: backend
    steps:
      - uses: actions/checkout@v4
      - name: Build backend Docker image
        run: docker build -t tgfeed-backend-test .

  web:
    runs-on: ubuntu-latest
    defaults:
      run:
        working-directory: web
    steps:
      - uses: actions/checkout@v4
      - name: Build web Docker image
        run: docker build -t tgfeed-web-test .

  importer:
    runs-on: ubuntu-latest
    defaults:
      run:
        working-directory: telegram-importer
    steps:
      - uses: actions/checkout@v4
      - name: Build importer Docker image
        run: docker build -t tgfeed-importer-test .
```

Файл должен лежать здесь:

```text
.github/workflows/build.yml
```

GitHub Actions не должен хранить Telegram API keys, `.env`, `.session` и видео.

## Частые команды

Запуск:

```powershell
docker compose up -d --build
```

Остановка:

```powershell
docker compose down
```

Полная пересборка frontend:

```powershell
docker compose rm -sf web
docker rmi tgfeed-web
docker compose build web --no-cache
docker compose up -d web
```

Полная пересборка backend:

```powershell
docker compose rm -sf backend
docker rmi tgfeed-backend
docker compose build backend --no-cache
docker compose up -d backend
```

Полная пересборка importer:

```powershell
docker compose rm -sf telegram-importer
docker rmi tgfeed-telegram-importer
docker compose build telegram-importer --no-cache
docker compose up -d telegram-importer
```

Проверить контейнеры:

```powershell
docker compose ps
```

## Проблемы и ограничения

* Приложение рассчитано на один Telegram-чат.
* Telegram-сессия локальная и не должна попадать в GitHub.
* Видео хранятся локально в `storage/videos`.
* GitHub не подходит для хранения самих видео.
* Кнопку импорта не нужно нажимать много раз подряд.
* Большие импорты лучше запускать постепенно: сначала 20–50 сообщений, потом 100–500.
* Длительность может отсутствовать, если Telegram не отдал metadata. В таком случае frontend пытается считать длительность через браузер после загрузки видео.

## Авторизация

Сейчас авторизация минимальная: один администратор из `.env`.

```env
ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123
```

В будущем можно добавить:

* нормальную регистрацию;
* роли пользователей;
* JWT с истечением срока;
* хранение пользователей в PostgreSQL;
* личные лайки и историю просмотров;
* публичный режим просмотра без админ-доступа.

## Идеи для развития

* Бесконечная вертикальная лента как TikTok.
* Swipe вверх/вниз.
* Поиск по видео.
* Категории и теги.
* Автоматические названия видео через AI.
* Генерация превью.
* Удаление видео через интерфейс.
* Импорт по расписанию.
* Поддержка нескольких Telegram-чатов.
* Деплой на VPS.
* Публичный доступ по домену.
* HTTPS через Nginx/Caddy.
