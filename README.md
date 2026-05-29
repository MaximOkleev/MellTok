# TGFeed

TGFeed — веб-приложение для импорта и просмотра видео из Telegram-чата в формате короткой ленты.

Проект работает локально через Docker Compose и состоит из четырёх частей:

* `backend` — Kotlin + Spring Boot API;
* `web` — React + TypeScript frontend;
* `telegram-importer` — Python-сервис для импорта видео из Telegram;
* `postgres` — база данных PostgreSQL.

## Возможности

* Регистрация пользователей.
* Авторизация через JWT.
* JWT с ограниченным сроком действия.
* Роли пользователей:

   * `ADMIN`;
   * `USER`.
* Хранение пользователей в PostgreSQL.
* Публичный просмотр ленты без входа.
* Импорт видео из Telegram только для администратора.
* Личные лайки пользователей.
* Личная история просмотров.
* Счётчик просмотров.
* Счётчик лайков.
* Отображение длительности видео.
* Локальное хранение скачанных видео.
* Запуск всего проекта через Docker Compose.
* Проверка сборки через GitHub Actions.

## Стек

### Backend

* Kotlin
* Spring Boot
* Spring Web
* Spring Data JPA
* PostgreSQL
* Gradle
* JWT на HMAC-SHA256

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
* GitHub Actions

## Структура проекта

```text
TgFeed/
│
├── backend/
│   └── src/main/kotlin/com/tgfeed/
│       ├── controller/
│       ├── dto/
│       ├── model/
│       ├── repository/
│       └── service/
│
├── web/
│   └── src/
│       ├── main.tsx
│       ├── style.css
│       └── assets/
│
├── telegram-importer/
│   ├── server.py
│   ├── importer.py
│   ├── common.py
│   ├── login.py
│   └── list_chats.py
│
├── storage/
│   └── videos/
│
├── docker-compose.yml
├── .env.example
├── .gitignore
└── README.md
```

## Что не нужно загружать в GitHub

В репозиторий нельзя добавлять секреты, Telegram-сессию, видео, локальные базы и временные файлы.

Пример `.gitignore`:

```gitignore
.env

*.session
*.session-journal
*.session-wal
*.session-shm

storage/videos/*
!storage/videos/.gitkeep

telegram-importer/data/*
!telegram-importer/data/.gitkeep

telegram-importer/sessions/*
!telegram-importer/sessions/.gitkeep

**/build/
**/.gradle/
**/node_modules/
**/dist/

.idea/
.vscode/
```

## Переменные окружения

Создайте `.env` на основе `.env.example`:

```powershell
copy .env.example .env
```

Откройте файл:

```powershell
notepad .env
```

Пример:

```env
# Telegram API
API_ID=12345678
API_HASH=your_telegram_api_hash

TG_API_ID=12345678
TG_API_HASH=your_telegram_api_hash
TG_CHAT_ID=-1001234567890

# Admin account
ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123

# Internal security
IMPORT_TOKEN=change-this-import-token
JWT_SECRET=change-this-long-random-secret

# Database
POSTGRES_DB=tgfeed
POSTGRES_USER=tgfeed
POSTGRES_PASSWORD=tgfeed

# Service URLs inside Docker
IMPORTER_URL=http://telegram-importer:8090
BACKEND_URL=http://backend:8080

# Import settings
IMPORT_LIMIT_PER_RUN=20
IMPORT_STOP_AFTER_IMPORTED_HITS=5
```

Важно: реальные значения `.env` не должны попадать в GitHub.

## Получение Telegram API ID и API HASH

1. Откройте:

   ```text
   https://my.telegram.org
   ```

2. Войдите по номеру телефона.

3. Перейдите в:

   ```text
   API Development Tools
   ```

4. Создайте приложение.

5. Скопируйте:

   ```text
   api_id
   api_hash
   ```

## Первый запуск

В корне проекта:

```powershell
cd D:\TgFeed
docker compose up -d --build
```

После запуска сервисы доступны здесь:

```text
Frontend:          http://localhost:5173
Backend API:       http://localhost:8080
Telegram Importer: http://localhost:8090
PostgreSQL:        localhost:5432
```

## Авторизация Telegram Importer

Перед импортом нужно один раз войти в Telegram:

```powershell
docker compose run --rm telegram-importer python login.py
```

Введите номер телефона и код из Telegram.

Проверить список чатов:

```powershell
docker compose run --rm telegram-importer python list_chats.py
```

Проверить, что importer работает:

```powershell
Invoke-RestMethod http://localhost:8090/health
```

Ожидаемый ответ:

```text
status: ok
chatConfigured: True
```

## Веб-приложение

Откройте:

```text
http://localhost:5173
```

Доступны два режима:

* просмотр без входа;
* вход/регистрация пользователя.

Администратор создаётся автоматически из `.env`:

```env
ADMIN_USERNAME=admin
ADMIN_PASSWORD=admin123
```

По умолчанию:

```text
Логин: admin
Пароль: admin123
```

Обычные пользователи могут регистрироваться через форму регистрации.

## Роли

### USER

Обычный пользователь может:

* смотреть публичную ленту;
* входить в аккаунт;
* ставить лайки;
* иметь личную историю просмотров;
* видеть свои состояния `likedByMe` и `viewedByMe`.

### ADMIN

Администратор может всё, что пользователь, а также:

* запускать импорт видео из Telegram;
* обновлять ленту после импорта.

Кнопка `Загрузить из Telegram` показывается только пользователю с ролью `ADMIN`.

## JWT

После входа или регистрации backend возвращает JWT:

```json
{
  "token": "...",
  "username": "admin",
  "role": "ADMIN",
  "expiresAt": 1760000000
}
```

Frontend хранит токен в `localStorage`.

Если срок действия токена истёк, frontend удаляет сессию и просит войти заново.

## Основные API

### Регистрация

```http
POST /api/auth/register
```

Тело запроса:

```json
{
  "username": "user1",
  "password": "1234"
}
```

Ответ:

```json
{
  "token": "...",
  "username": "user1",
  "role": "USER",
  "expiresAt": 1760000000
}
```

### Вход

```http
POST /api/auth/login
```

Тело запроса:

```json
{
  "username": "admin",
  "password": "admin123"
}
```

### Получить ленту

```http
GET /api/videos/feed?limit=8
```

Можно без авторизации. Если передать JWT, backend дополнительно вернёт `likedByMe` и `viewedByMe`.

### Получить файл видео

```http
GET /api/videos/{id}/file
```

### Поставить лайк

```http
POST /api/videos/{id}/like
Authorization: Bearer <token>
```

### Засчитать просмотр

```http
POST /api/videos/{id}/view
Authorization: Bearer <token>
```

### Запустить импорт из Telegram

```http
POST /api/admin/import/telegram
Authorization: Bearer <admin-token>
```

Только для `ADMIN`.

## Импорт видео

### Через интерфейс

1. Войдите как `ADMIN`.
2. Нажмите:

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

Важно: `limit` — это количество сообщений Telegram-чата, которые importer просмотрит, а не количество видео. Если указать `limit: 100`, importer просмотрит 100 сообщений и скачает только те, где есть видео.

## Локальные данные

Видео хранятся здесь:

```text
storage/videos/
```

Кэш импортера хранится здесь:

```text
telegram-importer/data/
```

Telegram-сессия хранится здесь:

```text
telegram-importer/sessions/
```

Эти данные не нужно коммитить в GitHub.

## Логи

Backend:

```powershell
docker compose logs -f backend
```

Frontend/Nginx:

```powershell
docker compose logs -f web
```

Telegram Importer:

```powershell
docker compose logs -f telegram-importer
```

PostgreSQL:

```powershell
docker compose logs -f postgres
```

## Полная пересборка

```powershell
cd D:\TgFeed

docker compose down --remove-orphans

docker compose build --no-cache --progress=plain

docker compose up -d

docker compose ps
```

Проверка:

```powershell
Invoke-RestMethod http://localhost:8090/health
Invoke-RestMethod http://localhost:8080/api/videos/feed?limit=3
```

После обновления frontend откройте сайт и нажмите:

```text
Ctrl + Shift + R
```

## Если backend падает после изменения моделей

Если были добавлены новые таблицы (`users`, `video_likes`, обновлённые `video_views`) и старая база мешает запуску, для разработки можно снести volume базы:

```powershell
docker compose down -v
docker compose up -d --build
```

Внимание: `down -v` удаляет PostgreSQL-данные: пользователей, лайки, просмотры и записи видео в базе.

Видео-файлы в `storage/videos` останутся, если это обычная папка проекта.

## Очистка базы и повторный импорт

Зайти в PostgreSQL:

```powershell
docker compose exec postgres psql -U tgfeed -d tgfeed
```

Посмотреть таблицы:

```sql
\dt
```

Очистить видео, просмотры и лайки:

```sql
TRUNCATE TABLE video_views, video_likes, videos RESTART IDENTITY CASCADE;
```

Если хотите удалить пользователей тоже:

```sql
TRUNCATE TABLE video_views, video_likes, videos, users RESTART IDENTITY CASCADE;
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

## Ошибка `database is locked`

Ошибка:

```text
sqlite3.OperationalError: database is locked
```

Причина: несколько импортов одновременно используют одну Telegram SQLite-сессию.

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

Не удаляйте основной `.session`, иначе нужно будет заново входить в Telegram.

## Если видео не появляются

Проверьте, что importer и backend видят одну и ту же папку `/videos`:

```powershell
docker compose exec telegram-importer sh -c "ls -la /videos | head"
docker compose exec backend sh -c "ls -la /videos | head"
```

У обоих сервисов в `docker-compose.yml` должен быть общий volume:

```yaml
volumes:
  - ./storage/videos:/videos
```

## Если в группе видео больше, чем скачалось

`limit` в importer — это количество сообщений, а не количество видео.

Например:

```json
{
  "limit": 282
}
```

означает: проверить 282 последних сообщения. Если среди них 129 видео, будет скачано 129 видео.

Чтобы пройти глубже по истории:

```powershell
Invoke-RestMethod -Method POST http://localhost:8090/import `
  -Headers @{"X-Import-Token"="change-this-import-token"} `
  -ContentType "application/json" `
  -Body '{"limit":1000,"mode":"full"}'
```

## GitHub Actions

Создайте файл:

```text
.github/workflows/build.yml
```

Содержимое:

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

GitHub Actions проверяет сборку, но не должен запускать реальный импорт Telegram. Не добавляйте туда `.env`, Telegram API keys или `.session`.

## GitHub

Первый коммит:

```powershell
cd D:\TgFeed

git init
git add .
git commit -m "Initial TGFeed version"
```

Добавить удалённый репозиторий:

```powershell
git remote add origin https://github.com/YOUR_USERNAME/TgFeed.git
git branch -M main
git push -u origin main
```

Если ошиблись с origin:

```powershell
git remote remove origin
git remote add origin https://github.com/YOUR_USERNAME/TgFeed.git
```

Проверить:

```powershell
git remote -v
```

## Ограничения

* Проект рассчитан на один Telegram-чат.
* Видео хранятся локально.
* Telegram-сессия локальная.
* Большие видео могут занимать много места.
* GitHub не предназначен для хранения скачанных видео.
* Импорт не нужно запускать несколько раз одновременно.
* Для полноценного продакшена нужен VPS, домен, HTTPS и нормальная защита секретов.

## Возможные улучшения

* Поддержка нескольких Telegram-чатов.
* Удаление видео через интерфейс.
* Админ-панель управления пользователями.
* Смена пароля.
* Обновление JWT через refresh token.
* Автоматический импорт по расписанию.
* Генерация превью.
* Генерация названий через AI.
* Поиск по видео.
* Теги и категории.
* Деплой на VPS.
* HTTPS через Caddy или Nginx.