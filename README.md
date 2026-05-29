# TGFeed Full

TGFeed — веб-приложение в стиле TikTok для видео из одного Telegram-чата.

Состав:

- `backend/` — Kotlin + Spring Boot API, авторизация, база, выдача ленты, кнопка импорта.
- `web/` — React + TypeScript + Vite, красивый вертикальный video feed.
- `telegram-importer/` — Python + Telethon, логин в Telegram, список чатов, импорт видео.
- `docker-compose.yml` — запуск PostgreSQL, backend, importer, web.
- `setup-gradle.ps1` — скачивает Gradle внутрь проекта в `tools/`, если нужен локальный запуск backend без Docker.

## Самый простой запуск через Docker

Скопируй env:

```powershell
copy .env.example .env
```

Открой `.env` и вставь Telegram-данные:

```env
TG_API_ID=12345678
TG_API_HASH=your_api_hash_here
TG_CHAT_ID=
```

Сначала логиним Telegram-аккаунт:

```powershell
docker compose build telegram-importer
docker compose run --rm telegram-importer python login.py
```

Потом получаем ID чата:

```powershell
docker compose run --rm telegram-importer python list_chats.py
```

Найди группу в списке и вставь её ID в `.env`:

```env
TG_CHAT_ID=-1001234567890
```

Теперь запускай всё:

```powershell
docker compose up --build
```

Открывай:

```text
http://localhost:5173
```

Первый зарегистрированный пользователь автоматически становится `ADMIN`. У него будет кнопка **Загрузить из Telegram**.

## Как работает импорт

Кнопка в вебе вызывает backend:

```text
POST /api/admin/telegram/import
```

Backend вызывает сервис импортёра:

```text
telegram-importer:8090/import
```

Импортёр:

1. Подключается к Telegram через Telethon.
2. Берёт новые сообщения из выбранного чата.
3. Скачивает видео в `storage/videos`.
4. Отправляет данные о видео в backend.
5. Backend сохраняет запись в PostgreSQL.

Видео не дублируются: Telegram `message_id` уникален в базе.

## Настройки импорта

В `.env`:

```env
IMPORT_LIMIT_PER_RUN=500
IMPORT_STOP_AFTER_IMPORTED_HITS=80
```

Для десятков тысяч видео не ставь сразу огромный лимит, лучше импортировать пачками. Например по 500–2000 видео за запуск.

## Локальный Gradle внутри проекта

В моей среде нельзя скачать Gradle из интернета прямо в ZIP, поэтому добавлен скрипт:

```powershell
.\setup-gradle.ps1
```

Он скачает Gradle в:

```text
tools/gradle-8.10.2
```

После этого можно собрать backend локально:

```powershell
cd backend
..\tools\gradle-8.10.2\bin\gradle.bat bootJar
```

Но для обычного запуска Gradle локально не нужен — Docker сам использует Gradle-образ.

## Частые проблемы

### Python dotenv не найден

Если запускаешь importer локально, поставь зависимости:

```powershell
cd telegram-importer
python -m pip install -r requirements.txt
```

### unable to open database file

Папки сессий создаются автоматически. Если ошибка осталась:

```powershell
mkdir telegram-importer\sessions
mkdir telegram-importer\data
```

### Backend build падает

Смотри полный лог:

```powershell
docker compose build backend --no-cache
```

## Дефолтные URL

```text
Web:     http://localhost:5173
Backend: http://localhost:8080
Importer health: http://localhost:8090/health
```


## Если кнопка импорта вернула 500

Сначала смотри реальные логи импортёра:

```powershell
docker compose logs --tail=200 telegram-importer
docker compose logs --tail=100 backend
```

Самые частые причины:

1. `TG_CHAT_ID` вставлен строкой, а это приватная группа. В этой версии ID автоматически приводится к числу, поэтому просто пересобери importer после обновления файлов.
2. Telegram-сессия не создана в контейнерной папке. Запусти:

```powershell
docker compose run --rm telegram-importer python login.py
docker compose run --rm telegram-importer python list_chats.py
```

3. В `.env` не заполнены `TG_API_ID`, `TG_API_HASH`, `TG_CHAT_ID`.
4. `IMPORT_TOKEN` разный у backend и importer. В корневом `.env` он должен быть один.

После правок:

```powershell
docker compose build telegram-importer --no-cache
docker compose up -d
```
