# MellTok

MellTok — приложение, которое собирает видео из Telegram-чата в персональную ленту коротких роликов. В репозитории сейчас реализованы:

- backend на Kotlin / Spring Boot;
- frontend на React / TypeScript / Vite;
- importer на Python / Telethon / Flask;
- PostgreSQL как основная база;
- SQLite как локальное состояние importer-а;
- Docker Compose для запуска всего стека;
- Flyway-миграции, скрипты резервного копирования и восстановления, конфигурация для smoke-проверки и чеклист приёмки.

Проект уже содержит пользовательскую ленту, авторизацию, админку, импорт из Telegram, AI-разметку превью, статистику, диагностику и служебные инструменты эксплуатации.

## Состав проекта

- `backend/` - Spring Boot API, бизнес-логика, модели, репозитории, миграции, тесты.
- `web/` - React UI. Основной экран, лента, плеер, авторизация, админский контент-центр.
- `telegram-importer/` - сервис авторизации Telegram-сессии, чтения чата, скачивания видео, генерации превью и отправки данных в backend.
- `storage/videos/` - локальное файловое хранилище видео и превью.
- `scripts/` - проверка, backup, restore, load-check SQL.
- `docker-compose.yml` - основной compose-файл.
- `docker-compose.smoke.yml` - отдельный smoke compose.
- `.env.example` - шаблон конфигурации.

## Основные возможности

### Пользователь

- Регистрация пользователя.
- Вход по username/password.
- Смена пароля.
- Хранение JWT в браузере.
- Автоматическое удаление просроченной авторизации из `localStorage`.
- Роли `USER` и `ADMIN`.
- Доступ к публичной ленте без авторизации там, где endpoint поддерживает optional user.
- Персональные функции только с bearer-токеном.

### Авторизация и безопасность

- Пароли хранятся через BCrypt.
- Есть поддержка миграции старых SHA-256 паролей: при успешном логине старый hash заменяется на BCrypt.
- JWT подписывается HMAC SHA-256.
- JWT имеет срок жизни через `JWT_TTL_SECONDS`.
- После смены пароля все ранее выданные JWT пользователя отзываются; ответ содержит новый токен для текущего входа. JWT без версии сессии совместимы до первой смены пароля после обновления.
- Последнего администратора нельзя понизить до `USER`; удаление своего аккаунта разрешено, кроме последнего администратора. Изменение ролей и удаление пользователей сериализуются блокировкой в базе, а права повторно проверяются после ожидания блокировки.
- Проверяется минимальная длина `JWT_SECRET` - 32 символа.
- Bootstrap администратора через `ADMIN_USERNAME` и `ADMIN_PASSWORD`.
- Админ создается только если обе переменные заданы и пользователя еще нет.
- `ADMIN_PASSWORD` должен быть не короче 12 символов.
- Для admin endpoint-ов требуется роль `ADMIN`.
- Для importer endpoint-ов используется отдельный `IMPORT_TOKEN`.
- Internal token сравнивается constant-time сравнением.
- CORS ограничивается `FRONTEND_ORIGIN`.
- Ошибки API возвращаются в стабильной JSON-форме.
- Stacktrace и внутренние сообщения не отдаются клиенту через стандартные настройки Spring error.
- Есть rate-limit interceptor для API-запросов.
- Есть operation logging filter.

### Лента и просмотр видео

- Главная случайная лента `/api/videos/feed`.
- Персональные рекомендации сайта `POST /api/videos/recommended/page`. Прежний `GET /api/videos/recommended` доступен для разовой подборки.
- Популярные видео `/api/videos/popular`.
- Новые видео `/api/videos/latest`.
- Избранное `/api/videos/favorites`.
- История просмотров `/api/videos/history`.
- Продолжить просмотр `/api/videos/continue-watching`.
- Поиск `/api/videos/search`.
- Фильтр по категории `/api/videos/category`.
- Фильтр по тегу `/api/videos/tag`.
- Ограничение размеров выдачи через `limit`, `page`, `size`.
- Поддержка `afterId` для latest.
- Исключение уже показанных id в recommended через `excludeIds`.
- Фильтрация скрытых пользователем видео.
- Фильтрация видео с открытой жалобой от пользователя.
- В публичной выдаче показываются только `ACTIVE` + `READY`.

### Поиск и сортировки

- Текстовый поиск по caption, category и tags.
- Поиск нормализует пробелы и приводит строку к lowercase.
- Фильтр по category.
- Фильтр по tag.
- Пагинация результата.
- Сортировки:
  - `relevance` / default - фактически по дате создания, новые выше;
  - `views` - по просмотрам;
  - `likes` - по лайкам;
  - `oldest` - старые выше;
  - `rating` - глобальная сортировка в базе по рейтингу: просмотры + лайки × 3 + избранное × 5 − открытые жалобы × 10.

Скрытые пользователем видео и видео с его открытыми жалобами исключаются до пагинации и подсчёта результатов. При равных значениях сортировки порядок уточняется по ID.

### Видео DTO

Каждое видео в API отдается с полями:

- `id`;
- `url`;
- `previewUrl`;
- `thumbnailSheetUrl`;
- `thumbnailSheetColumns`;
- `telegramMessageId`;
- `sourceMessageUrl`;
- `caption`;
- `views`;
- `likes`;
- `favoritesCount`;
- `reportsCount`;
- `rating`;
- `likedByMe`;
- `viewedByMe`;
- `favoriteByMe`;
- `progressSec`;
- `progressPercent`;
- `maxProgressSec`;
- `watchedSec`;
- `durationSec`;
- `category`;
- `tags`;
- `status`;
- `processingStatus`;
- `aiConfidence`;
- `categorySource`;
- `tagsSource`;
- `createdAt`.

### Сайт MellTok 2.0

На компьютере разделы и темы находятся слева, проигрыватель в центре, а очередь «Дальше» справа. В узком окне очередь перемещается под видео, навигация открывается кнопкой меню. В шапке доступны поиск с фильтрами, переключатель «Лента / Shorts» и профиль. Вход открывается по запросу, в том числе при попытке добавить видео в избранное.

| Адрес | Раздел |
| --- | --- |
| `/`, `/popular`, `/latest` | Главная, популярное, новое |
| `/watch/42?t=15`, `/shorts/42` | Ролик с указанного момента или в Shorts |
| `/search` | Поиск с параметрами `q`, `category`, `tag`, `sort` |
| `/continue`, `/history`, `/favorites` | Личная библиотека |
| `/settings` | Настройки профиля, пароля и автоперехода |
| `/admin` | Управление сайтом для администраторов |

После перехода из результатов к ролику кнопка «Назад» возвращает к списку. В открытой вкладке сайт хранит до 12 недавних состояний навигации. Для прямых переходов по ссылкам сервер должен возвращать `index.html` для клиентских маршрутов. В `web/nginx.conf` это уже настроено.

### Плеер

- Видеоплеер для выбранного видео.
- Список видео рядом с плеером.
- Переключение между режимами ленты.
- Автовыбор первого видео при загрузке коллекции.
- Автоматический переход к следующему видео можно включать/выключать.
- Сохранение прогресса просмотра.
- Шкала перемотки с текущим временем и длительностью.
- Кнопка «Поделиться» копирует адрес публичного ролика с необязательной отметкой времени.
- Компактная полоска прогресса в списке видео.
- Hover-миниатюра над полоской просмотра при наведении.
- Hover-миниатюра выбирает кадр из заранее сгенерированного ffmpeg contact sheet.
- Сохранение прогресса при уходе со страницы через `beforeunload` и `visibilitychange`.
- Throttle сохранения прогресса, чтобы не слать слишком много запросов.
- Фактически проигранное время измеряется отдельно от позиции: пауза, буферизация и перемотка не накручивают просмотр.
- Первый подтверждённый просмотр создаётся атомарно при сохранении достаточного progress; отдельная гонка `progress`/`view` отсутствует.
- Обработка ошибок загрузки видео.
- Локальное определение duration из HTML video metadata.
- Двойной клик по правой половине видео перематывает на 10 секунд вперед.
- Двойной клик по левой половине видео перематывает на 10 секунд назад.
- Есть Picture in Picture.
- Есть выбор скорости воспроизведения:
  - `0.5x`;
  - `0.75x`;
  - `1x`;
  - `1.25x`;
  - `1.5x`;
  - `2x`.
- Горячие клавиши:
  - Space - play/pause;
  - ArrowRight - перемотка на 10 секунд вперед;
  - ArrowLeft - перемотка на 10 секунд назад;
  - ArrowUp и ArrowDown меняют громкость в плеере и переключают ролики в Shorts.
  - `/` переводит фокус в поиск.
  - `T` переключает режим «Кинозал» на широком экране.
  - `M` - mute/unmute;
  - `F` - fullscreen;
  - `l` - лайк;
- Сохранение настройки auto-next в `localStorage`.

### Действия пользователя с видео

- Поставить лайк.
- Добавить или убрать из избранного.
- Отметить "не интересно".
- Пожаловаться на видео.
- Сохранить позицию просмотра.
- Сохранить максимальную достигнутую позицию.
- Засчитать просмотр.
- Открыть оригинальное сообщение Telegram, если есть `sourceMessageUrl`.

### Прогресс и retention

- Хранится текущая позиция `positionSec`.
- Хранится длительность `durationSec`.
- Хранится максимальная достигнутая позиция `maxPositionSec`.
- Хранится фактически проигранное время `watchedSec`; для старых записей `NULL` сохраняет совместимость прежней логики.
- Хранится `startedAt`.
- Хранится `lastOpenedAt`.
- Фиксируется completion.
- Фиксируется `completedAt`.
- Есть reward-флаги:
  - `rewarded25`;
  - `rewarded50`;
  - `rewarded90`.
- Есть флаг `quickExitPenalized`.
- Completion считается через `VideoScoring`.
- Если backend раньше не знал длительность видео, она может быть обновлена из progress payload.

### Персонализация и рекомендации

При открытии сайта с действующей сессией загружается персональная лента. Гость получает случайную подборку, затем каталог по убыванию ID. Основной плеер и Shorts используют одну очередь. Следующая порция запрашивается при переходе к последним трём роликам или прокрутке списка вниз. Поиск сохраняет свой запрос и фильтры. При ошибке можно повторить загрузку той же страницы.

Первый запрос `POST /api/videos/recommended/page?page=0` возвращает до 20 роликов, `sessionId`, `page` и `hasMore`. Пока есть продолжение, передавайте `sessionId` и увеличивайте `page` на единицу. Список выданных ID хранится в `recommendation_deliveries` отдельно для каждого пользователя и сессии. Записи старше суток очищаются ежечасно. Для нового сеанса просмотра снова запросите страницу 0. Когда непросмотренные кандидаты заканчиваются, сайт предлагает перейти к популярным.

Выдача страницы больше не создаёт показы. Сайт отправляет событие для активного видео после загрузки кадра, когда минимум половина плеера видна в активной вкладке одну секунду. Старые записи показов отражают прежнюю методику. Реальное время просмотра и позиция перемотки остаются разными показателями, признак завершённости `completed` определяет сервер.

После миграции V11 новые действия «Не интересно» хранят категорию и теги в записи скрытия. При отмене снимается только соответствующий штраф. Исторические веса до V11 сохраняются.

- У пользователя есть preferences по категориям и тегам.
- Preferences бывают типов `CATEGORY` и `TAG`.
- Score может расти или падать.
- Like усиливает предпочтения.
- Favorite усиливает предпочтения.
- View учитывается, отдельно учитываются повторные просмотры.
- Progress reward усиливает предпочтения на порогах просмотра.
- "Не интересно" понижает предпочтения.
- Report понижает предпочтения.
- Negative preferences исключают нежелательные категории и теги из рекомендаций.
- Recommended строится из нескольких пулов:
  - персональный пул по любимым категориям;
  - персональный пул по любимым тегам;
  - популярные видео;
  - exploration из новых и случайных видео.
- Уже просмотренные видео исключаются из recommended.
- Hidden video исключаются.
- Видео с открытой жалобой пользователя исключаются.
- `excludeIds` исключаются.
- Есть диверсификация:
  - не больше нескольких подряд видео одной категории;
  - ограничение повторения первого тега подряд;
  - deferred-кандидаты возвращаются, если нужно добрать лимит.

### Статусы видео

Видео имеет публичный статус:

- `ACTIVE` - доступно в ленте;
- `QUARANTINED` - скрыто из публичной ленты после модерации/жалоб;
- `DELETED` - удалено.

Видео имеет processing status:

- `READY` - готово к показу;
- `PROCESSING` - находится в обработке;
- `FAILED` - обработка завершилась ошибкой.

Ручной AI-анализ выполняется через устойчивую очередь `video_ai_jobs`. HTTP-запрос сразу возвращает идентификатор задания, а интерфейс опрашивает его состояние. Активные одинаковые запросы дедуплицируются; зависшее `PROCESSING`-задание повторно захватывается после истечения аренды. Backend фиксирует статус видео `PROCESSING` отдельной короткой транзакцией, выполняет внешний HTTP-запрос без открытой транзакции БД, а затем отдельно сохраняет `READY` или `FAILED`.

Источник метаданных:

- `IMPORT` - пришло из Telegram/importer;
- `AI` - создано или обновлено AI-анализом;
- `MANUAL` - вручную изменено администратором.

### Медиа и файлы

- Видео отдаются через `/api/videos/{id}/file`.
- Hover sheet отдается через `/api/videos/{id}/thumbnail-sheet`.
- `/api/videos/{id}/file` поддерживает HTTP byte ranges.
- Запрос без `Range` возвращает `200 OK` и весь файл.
- Запрос с `Range: bytes=start-end` возвращает `206 Partial Content`.
- В range-ответе выставляются `Accept-Ranges: bytes`, `Content-Range` и `Content-Length`.
- Некорректный range возвращает `416 Requested Range Not Satisfiable` с `Content-Range: bytes */{size}`.
- Range-отдача ограничивает поток запрошенным диапазоном, поэтому браузер загружает только нужный кусок файла.
- Preview отдается через `/api/videos/{id}/preview`.
- Thumbnail sheet отдается как JPEG contact sheet из 10 кадров.
- Preview имеет:
  - `Content-Disposition: inline`;
  - `ETag`;
  - `Last-Modified`;
  - public immutable cache на 7 дней;
  - `Content-Type: image/jpeg`.
- Content type видео определяется по расширению:
  - `.mp4` -> `video/mp4`;
  - `.webm` -> `video/webm`;
  - `.mov` -> `video/quicktime`;
  - иначе `application/octet-stream`.
- Файлы резолвятся через `VideoFileService`.
- Проверяется существование файлов.
- При upload считается SHA-256.
- Дубликаты по SHA-256 отклоняются.
- При удалении файлы сначала staged, затем финализируются после commit транзакции.
- При rollback staged-файлы восстанавливаются.
- Карантинные media остаются недоступны через публичные URL даже администратору.
- Для модерации администратор получает случайный grant на одно видео сроком 15 минут; постоянный JWT в media URL не помещается.
- Административные video/preview/thumbnail поддерживают Range, имеют `Cache-Control: no-store` и `Referrer-Policy: no-referrer`.

## Админка

### Контент-центр

Раздел «Управление» доступен из бокового меню и меню профиля администратора. Вкладки имеют отдельные адреса внутри `/admin` — `filters` (каталог), `editor`, `telegram`, `ai`, `stats`, `reports`, `users` и `system`. Из каталога можно открыть предпросмотр без перехода в публичную ленту. Административные ссылки на медиа не попадают в меню «Поделиться».

Возможности:

- загрузка списка админских видео;
- фильтрация видео по статусу;
- фильтрация по проблемам;
- выбор одного или нескольких видео;
- редактирование caption;
- редактирование category;
- редактирование tags;
- быстрые категории;
- быстрые теги;
- bulk-добавление тега;
- bulk-удаление тега;
- bulk-изменение категории;
- bulk-изменение статуса;
- bulk-delete;
- upload видео вручную;
- запуск AI-анализа выбранных видео;
- запуск AI-анализа видимой ленты;
- reprocess отдельного видео;
- запуск Telegram import;
- просмотр статуса importer-а;
- просмотр статистики;
- просмотр системной диагностики;
- просмотр и обработка жалоб;
- просмотр пользователей;
- смена роли пользователя;
- удаление пользователя.

### Быстрые категории

В frontend заведены быстрые категории:

- Мемы;
- Люди;
- Места;
- Быт;
- Еда;
- Игры;
- Животные;
- Транспорт;
- Спорт;
- Музыка;
- Другое.

### Быстрые теги

В frontend заведены быстрые теги:

- `мемы`;
- `платформа`;
- `общага`;
- `мурино`;
- `баня`;
- `молочное`;
- `мытищи`;
- `мем-нарезка`;
- `плохое качество`.

### Причины жалоб

В frontend заведены причины:

- Спам;
- Плохое качество;
- Дубликат;
- Не тот тег;
- Не та категория;
- Неподходящее видео;
- Проблема со звуком.

Можно указать custom reason.

### Админские видео

Backend поддерживает:

- список видео с пагинацией;
- фильтр `status`;
- фильтр `issue`;
- обновление metadata одного видео;
- обновление status одного видео;
- upload видео;
- reprocess одного видео;
- получение счетчиков причин жалоб по видео;
- удаление одного видео;
- bulk delete до 100 видео;
- bulk metadata update до 100 видео;
- bulk AI analyze до 100 видео.

Фильтры проблем `issue`:

- `no_category`;
- `no_tags`;
- `no_preview`;
- `no_duration`;
- `ai_review`;
- `failed`;
- `quarantined`.

### Жалобы и модерация

- Пользователь может создать одну открытую жалобу на видео.
- Повторная открытая жалоба того же пользователя на то же видео возвращает conflict.
- Жалоба хранит reason до 200 символов.
- Жалоба имеет status:
  - `OPEN`;
  - `CLOSED`;
  - `REJECTED`.
- Админ может смотреть жалобы по статусу.
- Админ видит:
  - id жалобы;
  - videoId;
  - userId;
  - reason;
  - status;
  - createdAt;
  - caption видео;
  - previewUrl;
  - category;
  - tags;
  - resolution;
  - resolvedAt;
  - reasonCounts по видео.
- Админ может закрыть жалобу.
- Админ может отклонить жалобу.
- При закрытии/отклонении можно сохранить resolution.
- При достижении `QUARANTINE_REPORT_THRESHOLD` открытых жалоб активное видео автоматически переводится в `QUARANTINED`.
- Админ может открыть карантинное видео через защищённый краткоживущий media grant.
- Действие «Вернуть в ленту» переводит готовое видео в `ACTIVE` и атомарно отклоняет все открытые жалобы на него.

### Пользователи

- Админ может получить список пользователей.
- Админ может изменить роль пользователя.
- Админ может удалить пользователя.
- Админ не может удалить сам себя.
- При удалении пользователя удаляются связанные пользовательские данные через `UserDataService`.

### Статистика

Админская статистика включает:

- общее количество видео;
- количество пользователей;
- общее количество просмотров;
- количество лайков;
- количество избранного;
- количество жалоб;
- новые видео сегодня;
- новые видео за неделю;
- средняя длительность;
- среднее количество лайков на видео;
- топ категорий;
- топ тегов;
- топ видео по просмотрам;
- топ видео по лайкам;
- топ видео по рейтингу;
- топ видео по избранному;
- спорные видео;
- retention;
- статистика импортов;
- сводка проблем.

Retention включает:

- average progress percent;
- completion rate percent;
- quick exit rate percent.

Import stats включает:

- downloaded;
- registered;
- duplicates;
- errors;
- previewed;
- withoutPreview;
- withoutCategory;
- withoutTags.

Problems summary включает:

- withoutPreview;
- withoutDuration;
- withoutCategory;
- withoutTags;
- quarantined;
- failedProcessing.

Дополнительные endpoint-ы аналитики:

- views by day;
- users by day;
- category analytics.

Category analytics включает:

- название категории;
- количество видео;
- просмотры;
- лайки;
- избранное;
- жалобы;
- средний рейтинг;
- средний процент прогресса.

### System diagnostics

Админская диагностика показывает:

- backend status;
- database status;
- importer status;
- Ollama status;
- storage directory;
- usable bytes;
- total bytes;
- configured max bytes;
- file count;
- database video count;
- orphan files;
- missing files.

Диагностика проверяет PostgreSQL через `select 1`, importer через `/health`, Ollama через configured URL и файловое хранилище через `VideoFileService`/filesystem.

## Telegram importer

Importer отвечает за Telegram-сессию, импорт, preview, AI metadata и локальное состояние задач.

### Отдельные скрипты importer-а

- `login.py` - авторизация persistent Telegram-сессии.
- `list_chats.py` - вывод доступных чатов для выбора `TELEGRAM_CHAT`.
- `importer.py` - CLI-импорт.
- `server.py` - Flask HTTP-сервис importer-а.
- `common.py` - конфигурация, SQLite, lock, Telethon client, helpers.

### Importer HTTP

- `GET /health` - health без import token.
- `POST /import` - импорт с `limit` и `mode`.
- `POST /import/scheduled` - scheduled incremental import.
- `POST /retry-failed` - повтор failed jobs.
- `POST /analyze-existing` - анализ уже загруженных видео.
- `POST /reprocess-existing` - повторный анализ и preview для существующих видео.
- `POST /cleanup` - удаление старых временных файлов.

Все endpoint-ы кроме `/health` требуют `X-Import-Token`.

### Import modes

- `incremental` - идет по новым сообщениям и останавливается после серии уже импортированных сообщений.
- `full` - проходит заданный лимит без early stop по imported streak.
- `retry` - используется при `/retry-failed`.

### Import job lifecycle

В SQLite `import_jobs` используются статусы:

- `DOWNLOADING`;
- `PROCESSING`;
- `READY`;
- `FAILED`.

Importer хранит:

- message id;
- status;
- file name;
- file hash;
- size bytes;
- attempts;
- last error;
- updated at.

Также есть:

- `imported_messages` для совместимости/быстрой проверки READY;
- `import_lock`, чтобы не запускать два импорта одновременно.

Если импорт уже идет, новый запуск возвращает `status: busy`.

### Что делает импорт одного сообщения

1. Проверяет, что сообщение содержит видео.
2. Берет duration, original file name и size из Telegram metadata.
3. Проверяет `MAX_VIDEO_SIZE_MB`.
4. Проверяет свободное место на диске.
5. Проверяет `MAX_STORAGE_BYTES`, если лимит включен.
6. Создает безопасное имя вида `tg_{messageId}.{extension}`.
7. Создает/обновляет job в SQLite.
8. Скачивает файл во временный `.{name}.part`.
9. После успешной загрузки атомарно переименовывает `.part` в итоговый файл.
10. Считает SHA-256.
11. Переводит job в `PROCESSING`.
12. Генерирует preview через ffmpeg.
13. Определяет duration через ffprobe, если Telegram не дал duration.
14. Генерирует thumbnail sheet из 10 кадров через ffmpeg.
15. Отправляет preview в Ollama для короткого описания.
16. Классифицирует описание в category/tags/confidence.
17. Отправляет видео в backend `/internal`.
18. Переводит job в `READY` или `FAILED`.
19. Пишет structured logs.

### AI metadata importer-а

Разрешенные категории:

- Мемы;
- Люди;
- Места;
- Быт;
- Еда;
- Игры;
- Животные;
- Транспорт;
- Спорт;
- Музыка;
- Другое.

Ollama используется для описания preview одним коротким предложением на русском. Затем локальные `CATEGORY_RULES` подбирают категорию и теги по ключевым словам. Если уверенность ниже 0.45, категория нормализуется в `Другое`.

Fallback tag: `видео`.

### Preview и media processing

- Preview создается командой `ffmpeg`.
- Кадр берется примерно с 1-й секунды.
- Preview сохраняется как `preview_{identity}.jpg`.
- Для reprocess используется новое имя `preview_re_{videoId}_{uuid}.jpg` на каждый запуск.
- Thumbnail sheet создается командой `ffmpeg`.
- Thumbnail sheet содержит 10 кадров в одну горизонтальную строку.
- Каждый кадр sheet-а приводится к 160x90.
- Thumbnail sheet сохраняется как `thumbs_{identity}.jpg`.
- Для reprocess используется новое имя `thumbs_re_{videoId}_{uuid}.jpg` на каждый запуск.
- Duration определяется через `ffprobe`.
- Старые временные файлы `.part`, `.tmp` и `.tmp.*` удаляются cleanup-ом.

### Backend registration

Importer отправляет в backend:

- `telegramMessageId`;
- `storedFileName`;
- `originalFileName`;
- `sourceChatId`;
- `sourceMessageUrl`;
- `sizeBytes`;
- `durationSec`;
- `previewFileName`;
- `thumbnailSheetFileName`;
- `caption`;
- `category`;
- `tags`;
- `fileHash`;
- `aiConfidence`.

Backend делает регистрацию идемпотентной:

- сначала проверяет `telegramMessageId`;
- затем проверяет реальный SHA-256 файла;
- сверяет переданный `fileHash`, если он есть;
- проверяет дубликаты по `fileHash`;
- сохраняет video как `READY`.

Если при регистрации нового сообщения найден дубликат по SHA-256, backend проверяет оригинал и отсутствие ссылок на новые файлы. Только при подтверждении (`duplicateOfFile`) импортёр удаляет собственные новые копии видео и миниатюр. Ранее существовавшие файлы и повторная регистрация того же сообщения остаются без изменений.

## Backend API

### Auth

| Method | Path | Назначение |
| --- | --- | --- |
| `POST` | `/api/auth/register` | Регистрация пользователя |
| `POST` | `/api/auth/login` | Логин |
| `POST` | `/api/auth/change-password` | Смена пароля авторизованного пользователя |

### Videos

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/videos/{id}/preview` | Получить JPEG-preview |
| `GET` | `/api/videos/{id}/thumbnail-sheet` | Получить JPEG sheet для hover-миниатюр |
| `GET` | `/api/videos/{id}/file` | Получить видеофайл |
| `GET` | `/api/videos/feed` | Случайная лента |
| `GET` | `/api/videos/popular` | Популярные видео |
| `GET` | `/api/videos/recommended` | Персональные рекомендации |
| `POST` | `/api/videos/recommended/page` | Очередная порция рекомендаций пользователя |
| `POST` | `/api/videos/{id}/impression?surface=recommended` | Показ активного ролика |
| `GET` | `/api/videos/latest` | Новые видео |
| `GET` | `/api/videos/favorites` | Избранное пользователя |
| `GET` | `/api/videos/history` | История просмотров |
| `GET` | `/api/videos/continue-watching` | Продолжить просмотр |
| `GET` | `/api/videos/search` | Поиск и фильтры |
| `GET` | `/api/videos/category` | Видео по категории |
| `GET` | `/api/videos/tag` | Видео по тегу |
| `POST` | `/api/videos/{id}/progress` | Сохранить прогресс |
| `POST` | `/api/videos/{id}/like` | Лайк |
| `POST` | `/api/videos/{id}/favorite` | Toggle избранного |
| `POST` | `/api/videos/{id}/not-interested` | Скрыть из рекомендаций |
| `POST` | `/api/videos/{id}/report` | Пожаловаться |
| `POST` | `/api/videos/{id}/view` | Засчитать просмотр |

### Admin videos

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/videos` | Админский список видео |
| `PATCH` | `/api/admin/videos/{id}` | Обновить caption/category/tags |
| `PATCH` | `/api/admin/videos/{id}/status` | Обновить status |
| `POST` | `/api/admin/videos/upload` | Upload видео |
| `POST` | `/api/admin/videos/{id}/reprocess` | Поставить повторный AI-анализ одного видео в очередь |
| `GET` | `/api/admin/videos/{id}/report-reasons` | Счетчики причин жалоб |
| `DELETE` | `/api/admin/videos/{id}` | Удалить видео |
| `POST` | `/api/admin/videos/bulk-delete` | Массовое удаление |
| `PATCH` | `/api/admin/videos/bulk-meta` | Массовое изменение metadata/status |
| `POST` | `/api/admin/videos/ai-analyze` | Поставить AI-анализ списка видео в очередь |
| `GET` | `/api/admin/videos/ai-jobs/{jobId}` | Получить статус и результат AI-задания |

### Admin import

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/import/telegram/health` | Проверить importer |
| `POST` | `/api/admin/telegram/import` | Запустить Telegram import |
| `POST` | `/api/admin/import/telegram` | То же самое, альтернативный путь |

### Admin reports

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/reports` | Список жалоб по статусу |
| `POST` | `/api/admin/reports/{id}/close` | Закрыть жалобу |
| `POST` | `/api/admin/reports/{id}/reject` | Отклонить жалобу |

### Admin users

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/users` | Список пользователей |
| `PATCH` | `/api/admin/users/{id}/role` | Изменить роль |
| `DELETE` | `/api/admin/users/{id}` | Удалить пользователя |

### Admin stats

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/stats` | Общая статистика |
| `GET` | `/api/admin/stats/views-by-day` | Просмотры по дням |
| `GET` | `/api/admin/stats/users-by-day` | Регистрации и активные пользователи по дням |
| `GET` | `/api/admin/stats/categories` | Аналитика категорий |

### Admin system

| Method | Path | Назначение |
| --- | --- | --- |
| `GET` | `/api/admin/system` | Системная диагностика |

### Internal

| Method | Path | Назначение |
| --- | --- | --- |
| `POST` | `/internal` | Регистрация импортированного видео |
| `POST` | `/internal/import-runs` | Сохранение метрик запуска importer-а |

## База данных

### Основные таблицы PostgreSQL

- `users` - пользователи.
- `videos` - видео и metadata.
- `video_likes` - лайки.
- `video_views` - уникальные просмотры пользователя по видео.
- `video_view_events` - события повторных просмотров.
- `video_favorites` - избранное.
- `video_progress` - прогресс просмотра.
- `video_reports` - жалобы.
- `user_preferences` - персональные веса категорий/тегов.
- `hidden_videos` - "не интересно".
- `import_runs` - агрегированные метрики импортов.

### Ограничения и индексы

- Unique username.
- Unique `telegram_message_id`.
- Unique `file_hash`.
- Unique like `(user_id, video_id)`.
- Unique favorite `(user_id, video_id)`.
- Unique progress `(user_id, video_id)`.
- Unique hidden video `(user_id, video_id)`.
- Unique open report через partial index.
- Unique preference `(user_id, type, value)`.
- Индексы по дате видео, category, status, processing status.
- Индексы по user/video для likes/views/progress/reports/preferences.
- Индекс по `video_view_events.watched_at`.
- Индекс по `import_runs.created_at`.
- Foreign keys с `ON DELETE CASCADE`.

### Миграции

- `V1__initial_schema.sql` - основная схема.
- `V2__upgrade_existing_schema.sql` - upgrade старой схемы, добавление новых колонок/таблиц/индексов.
- `V3__cascade_foreign_keys.sql` - переустановка FK с cascade.
- `V4__video_thumbnail_sheets.sql` - поле для JPEG sheet-а hover-миниатюр.

Hibernate работает с `ddl-auto: validate`, схема должна соответствовать миграциям.

## Конфигурация

Основной шаблон - `.env.example`.

Обязательные значения для первого запуска:

- `POSTGRES_PASSWORD`;
- `JWT_SECRET`;
- `IMPORT_TOKEN`;
- `TELEGRAM_API_ID`;
- `TELEGRAM_API_HASH`;
- `TELEGRAM_CHAT`.

Опциональные/важные значения:

- `POSTGRES_DB`;
- `POSTGRES_USER`;
- `ADMIN_USERNAME`;
- `ADMIN_PASSWORD`;
- `IMPORTER_URL`;
- `BACKEND_URL`;
- `OLLAMA_URL`;
- `OLLAMA_MODEL`;
- `IMPORT_LIMIT_PER_RUN`;
- `IMPORT_STOP_AFTER_IMPORTED_HITS`;
- `MAX_VIDEO_SIZE_MB`;
- `MAX_UPLOAD_SIZE`;
- `MAX_STORAGE_BYTES`;
- `AUTO_IMPORT_ENABLED`;
- `AUTO_IMPORT_INTERVAL_SECONDS`;
- `JWT_TTL_SECONDS`;
- `FRONTEND_ORIGIN`;
- `QUARANTINE_REPORT_THRESHOLD`;
- `RATE_LIMIT_WINDOW_SECONDS`;

`MAX_STORAGE_BYTES=0` отключает configured quota.

Существующая установка: см. [переход на MellTok](#переход-существующей-установки-на-melltok).

## Первый запуск

Требования:

- Docker Desktop с Compose;
- Telegram API ID/hash;
- Ollama-compatible vision model, если нужен AI-анализ metadata;
- ffmpeg/ffprobe внутри importer image.

1. Создать локальный `.env`:

   ```powershell
   Copy-Item .env.example .env
   ```

2. Заполнить обязательные значения.

3. Поднять PostgreSQL:

   ```powershell
   docker compose up -d postgres
   ```

4. Авторизовать Telegram-сессию:

   ```powershell
   docker compose run --rm telegram-importer python login.py
   ```

5. Посмотреть чаты и выбрать `TELEGRAM_CHAT`:

   ```powershell
   docker compose run --rm telegram-importer python list_chats.py
   ```

6. Запустить весь стек:

   ```powershell
   docker compose up -d --build
   docker compose ps
   ```

Адреса:

- frontend: `http://localhost:5173`;
- backend: `http://localhost:8080`;
- importer health: `http://localhost:8090/health`.

## Переход существующей установки на MellTok

Для новой установки достаточно `.env.example` и инструкции первого запуска. При обновлении выполните шаги ниже: Compose теперь называется `melltok`, поэтому без явной настройки он создаст новые тома.

1. До обновления сохраните резервную копию базы и медиа командой `.\scripts\backup.ps1`. Найдите имена действующих томов. Для прежней стандартной установки их можно посмотреть так:

   ```powershell
   docker inspect tgfeed-postgres --format '{{range .Mounts}}{{println .Name .Destination}}{{end}}'
   docker inspect tgfeed-prometheus --format '{{range .Mounts}}{{println .Name .Destination}}{{end}}'
   docker inspect tgfeed-grafana --format '{{range .Mounts}}{{println .Name .Destination}}{{end}}'
   ```

2. Остановите старый стек старым compose-файлом через `docker compose down` без `--volumes`. Если исходники уже обновлены, возьмите compose-файл предыдущей версии и укажите прежнее имя проекта через `-p`. Не запускайте два стека с общей базой или хранилищем.
3. Сохраните прежние `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `JWT_SECRET` и другие секреты в действующем `.env`. Добавьте фактические имена томов из первого шага. Например:

   ```dotenv
   MELLTOK_POSTGRES_VOLUME=tgfeed_postgres_data
   MELLTOK_PROMETHEUS_VOLUME=tgfeed_prometheus_data
   MELLTOK_GRAFANA_VOLUME=tgfeed_grafana_data
   ```

   Если сервис мониторинга не использовался, соответствующую строку можно пропустить. Не подменяйте прежний `.env` шаблоном: имя уже созданной базы и роль PostgreSQL не меняются при пересоздании контейнера.
4. Запустите `docker compose up -d --build`, проверьте `docker compose ps`, откройте прежний адрес сайта и убедитесь, что видны старые ролики и работает вход.

Медиа, состояние импорта и Telegram-сессия остаются в прежних каталогах. При загрузке сайта на том же адресе браузер переносит вход, настройки плеера и очередь прогресса в ключи MellTok.

## Импорт

Быстрый запуск из корня проекта:

```powershell
.\import.ps1
.\import.ps1 full
.\import.ps1 incremental -Limit 50
```

Скрипт берёт `IMPORT_TOKEN` из `.env` или переменной окружения, отправляет запрос в importer и сразу открывает `docker compose logs -f telegram-importer`.

Через админку:

- открыть Content Center;
- перейти во вкладку Telegram;
- проверить importer health;
- запустить import.

Через importer напрямую:

```powershell
$headers = @{ 'X-Import-Token' = $env:IMPORT_TOKEN }
Invoke-RestMethod -Method Post http://localhost:8090/import -Headers $headers -ContentType application/json -Body '{"limit":100,"mode":"incremental"}'
Invoke-RestMethod -Method Post http://localhost:8090/retry-failed -Headers $headers -ContentType application/json -Body '{"limit":50}'
```

Через backend admin proxy:

```powershell
Invoke-RestMethod -Method Post http://localhost:8080/api/admin/import/telegram -Headers @{ Authorization = "Bearer $token" } -ContentType application/json -Body '{"limit":100,"mode":"incremental"}'
```

## Публикация сайта

Для первого запуска нужен Linux VPS с Docker Engine и Compose 2.24.4 или новее, публичным IP и доменом или поддоменом. Размер диска выбирайте по объёму `storage/videos` с запасом на новые ролики, базу и сборку образов. Для видео также проверьте лимит исходящего трафика VPS.

1. Направьте DNS-запись A на IPv4 сервера. Добавляйте AAAA только при настроенном IPv6. Разрешите входящие TCP 80 и 443; Caddy выпустит сертификат и будет обновлять его.
2. Скопируйте исходники на сервер. Создайте `.env` по шаблону и задайте `MELLTOK_DOMAIN` (например, `video.example.com`, без `https://`). Секреты задавайте на сервере. Для переноса базы, роликов и Telegram-сессии используйте раздел о резервном копировании ниже. Сохраняйте исходное имя базы и роль при переносе; восстановите копию по командам ниже до запуска всего стека. Если база уже содержит пользователей, оставьте прежний JWT-секрет только если нужно сохранить действующие токены.
3. Проверьте и запустите конфигурацию сайта:

   ```sh
   docker compose -f docker-compose.yml -f docker-compose.site.yml config --quiet
   docker compose -f docker-compose.yml -f docker-compose.site.yml up -d --build
   docker compose -f docker-compose.yml -f docker-compose.site.yml ps
   ```

4. Откройте сайт с телефона через мобильную сеть. Проверьте гостевую ленту, воспроизведение и перемотку, регистрацию, вход и избранное. Проверьте, что контейнеры PostgreSQL, backend и импортера не публикуют порты на хосте.

Для переноса существующей установки сначала поднимите только PostgreSQL на **новом** сервере. Восстановите доверенную резервную копию до запуска backend и импортера:

```sh
docker compose -f docker-compose.yml -f docker-compose.site.yml up -d --wait postgres
docker compose -f docker-compose.yml -f docker-compose.site.yml exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < /secure/backup/database.sql
tar -xzf /secure/backup/files.tar.gz -C .
```

Храните резервную копию вне репозитория: в ней есть данные пользователей и Telegram-сессия. После восстановления запустите весь стек командой из шага 3.

Сайт и API доступны на одном адресе. Гостевая лента доступна всем, кто откроет ссылку; поисковым системам отправляется просьба не индексировать сайт. Перед переносом проверьте, что опубликованные ролики можно показывать этой аудитории. Мониторинг запускается только при включении профиля `monitoring`; его порты не публикуются. Если нужен Ollama на Linux, укажите доступный из контейнеров адрес через `OLLAMA_URL`.

## Backup и restore

Создать backup PostgreSQL + media/import-state:

```powershell
.\scripts\backup.ps1
```

Восстановить backup:

```powershell
.\scripts\restore.ps1 -BackupDirectory .\backups\20260714-120000 -ConfirmDataReplacement
```

Restore должен выполняться только в нужный MellTok stack, потому что он заменяет данные.

## Проверка

Скрипт общей локальной проверки:

```powershell
.\scripts\verify.ps1
```

Он запускает:

- `docker compose config --quiet`;
- backend tests;
- тесты и production-сборку frontend;
- проверку синтаксиса и тесты importer-а.

Отдельно:

```powershell
cd backend
.\gradlew.bat test --no-daemon
```

```powershell
cd web
npm run build
```

```powershell
python -m py_compile telegram-importer\common.py telegram-importer\importer.py telegram-importer\server.py
```

## Проверка MellTok перед показом

Автоматическая проверка: `.\scripts\verify.ps1`. Для ручной проверки нужен запущенный стек и несколько уже опубликованных роликов.

| Сценарий | Что проверить |
| --- | --- |
| Гость | В приватном окне открыть главную: лента появляется без входа, ролик воспроизводится и перематывается. |
| Shorts | Включить Shorts, переключить несколько роликов колесом и свайпом на телефоне. |
| Навигация | Открыть ролик из поиска, вернуться кнопкой «Назад», проверить фильтры и позицию списка. |
| Прямая ссылка | Скопировать адрес с отметкой времени, открыть в новой вкладке и сверить ID и позицию. |
| Управление | Открыть следующую страницу каталога, посмотреть ролик, закрыть предпросмотр и проверить сохранение страницы. |
| Поиск | Найти известный ролик по подписи, открыть его из результатов и очистить поиск. |
| Аккаунт | Создать тестовый аккаунт, сохранить ролик в избранном, перезагрузить страницу, снова открыть избранное. |
| Прогресс | Посмотреть часть ролика, открыть другой, затем вернуться через «Продолжить просмотр». |
| Импорт | В админке проверить состояние Telegram, импортировать ролик из настроенного чата и убедиться, что готовое видео появилось в гостевой ленте. |
| Обновление | После перехода на MellTok открыть существующее видео и проверить сохранённый вход, настройки плеера и данные аккаунта. |

## Логи и ошибки

- Importer пишет JSON-like structured logs.
- Backend имеет operation logging filter.
- В логах используются operation, status, duration, user/video identifiers там, где они известны.
- Пароли, bearer token, import token и Telegram session data намеренно не логируются.

HTTP-статусы ожидаемых ошибок:

- `400` - validation/bad request;
- `401` - unauthorized;
- `403` - forbidden;
- `404` - not found;
- `409` - conflict;
- `502` - external service/importer/AI failure;
- `500` - unexpected internal error.

## Идеи после первого показа

- Разбить большой `web/src/main.tsx` на компоненты, hooks, API client и типы.
- Добавить frontend e2e smoke tests; unit-тесты очереди прогресса уже есть.
- Расширить importer unit tests за пределы отказов и повторных попыток.
- Добавить проверку конфигураций Compose в CI. Тесты импортера уже запускаются в CI.
- Нормализовать tags в отдельную таблицу или PostgreSQL array/jsonb, если поиск/аналитика тегов будут расти.
- Почистить служебные/старые файлы и убедиться, что `__pycache__`, `.env`, логи и локальные session/data не попадают в git.
