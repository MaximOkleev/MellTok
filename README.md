<p align="center">
  <img src="web/public/mell-512.png" width="70" alt="Логотип MellTok">
</p>

<h1 align="center">MellTok</h1>
<p align="center">Нарезки со стримов Меллстроя</p>

<p align="center">
  <a href="https://github.com/MellTok"><img alt="Организация MellTok" src="https://img.shields.io/badge/Organization-MellTok-18181b?logo=github&amp;logoColor=white"></a>
  <a href="https://t.me/MellTokMellTok"><img alt="Новости MellTok в Telegram" src="https://img.shields.io/badge/Telegram-MellTok-229ED9?logo=telegram&amp;logoColor=white"></a>
  <a href="https://github.com/MellTok/MellTok/releases/latest"><img alt="Последний релиз" src="https://img.shields.io/github/v/release/MellTok/MellTok?label=release&amp;color=d92e36"></a>
  <a href="https://github.com/MellTok/MellTok/actions/workflows/build.yml"><img alt="Build MellTok" src="https://github.com/MellTok/MellTok/actions/workflows/build.yml/badge.svg?branch=main"></a>
</p>

В MellTok можно листать нарезки в Shorts, искать моменты со стримов Меллстроя по описанию или кадру и собирать любимые эпизоды в коллекции. Администратор добавляет ролики из Telegram или загружает их вручную. Проект теперь работает и на автономном облачном сервере в режиме закрытой беты. Видеозаписи в репозиторий не входят.

**Облачная бета:** [Открыть MellTok](https://melltok.130-193-35-62.sslip.io/) · [Как войти и установить приложение](docs/cloud-user-guide.md) · [Новости](https://t.me/MellTokMellTok)

**Готовится выпуск 1.1.0 (облачная бета):** [Примечания к выпуску](docs/release-1.1.md) · [История выпусков](https://github.com/MellTok/MellTok/releases)

## Возможности

- **Просмотр:** обычный плеер и Shorts, скорость, перемотка, автопереход и ссылки на конкретный момент.
- **Поиск:** подписи, категории, теги и похожие кадры с переходом к найденному эпизоду; при недоступности модели остаётся текстовый поиск.
- **Библиотека:** избранное, история, коллекции, личные подборки и продолжение просмотра.
- **Рекомендации:** персональная лента с учётом интересов и истории просмотров.
- **PWA:** адаптивный интерфейс и установка из браузера; офлайн-видео доступны только в локальном режиме, не в закрытой облачной бете.
- **Импорт и администрирование:** Telegram, ручная загрузка, проверка и карантин, контент-центр, диагностика и аудит.
- **Хранение:** PostgreSQL, миграции Flyway, квоты, проверяемые резервные копии.

## Интерфейс

![Обычная лента MellTok](docs/screenshots/desktop-brand-v3.png)

<details>
<summary>Поиск и мобильный режим Shorts</summary>

<p>
  <img src="docs/screenshots/search-brand-v3.png" width="650" alt="Поиск по демонстрационному каталогу">
  <img src="docs/screenshots/shorts-brand-v3.png" width="220" alt="Мобильный режим Shorts">
</p>

</details>

Скриншоты сделаны в настоящей тестовой веб-сборке; демонстрационные видео искусственные, без звука и без данных рабочего каталога.

## Технологии и архитектура

| Компонент | Технологии |
|---|---|
| Web | React 19, TypeScript, Vite, PWA |
| Backend | Kotlin, Spring Boot, Java 17, OpenAPI |
| Данные | PostgreSQL 16, Flyway |
| Импорт и поиск | Python, Telethon, FFmpeg, CLIP/ONNX; локальная Ollama для дополнительного анализа |
| Развёртывание | Docker Compose, nginx, Caddy, Prometheus, Grafana |
| Проверки | GitHub Actions, Gradle/JUnit, Node.js, Python unittest, Playwright |

```mermaid
flowchart LR
    Client["Браузер / PWA"] --> Web["nginx / React"]
    subgraph Server["Облачный профиль"]
        Web --> API["Kotlin API"]
        API --> DB[("PostgreSQL / очередь ИИ")]
        API --> Media[("Медиа")]
        API --> Scanner["Изолированный ClamAV / FFmpeg"]
        Importer["Telegram-импортёр · опционально"] --> API
        Importer --> Media
        API -. расширенный поиск .-> Search["CLIP · опционально"]
        Search --> Media
    end
    subgraph Laptop["Компьютер владельца · по запросу"]
        Worker["AI worker"] --> AI["Локальная Ollama"]
    end
    Worker -->|"Приватный API / HTTPS"| API
```

[Облачный профиль](docs/cloud-profile.md) реализован отдельно от существующего локального запуска. Просмотр, библиотека и текстовый поиск не требуют доступного компьютера-исполнителя. PostgreSQL, служебные сервисы и закрытый API не публикуются наружу. Сервер Yandex Cloud работает по HTTPS с 31.12.2026. Приватный worker на ноутбуке подключается по защищённому каналу и запускается по запросу; при его отключении базовый функционал сайта остаётся доступен.

## Быстрый запуск для разработки

Требования: Docker с Compose v2 и Python 3.11+. На Windows вместо `python3` можно использовать `py -3`.

```bash
git clone https://github.com/MellTok/MellTok.git
cd MellTok
python3 scripts/dev.py
```

Откройте **http://127.0.0.1:15173**. Создаётся пустая изолированная база; пароль тестового администратора находится в локальном `.env.dev`. Первый запуск требует загрузки образов и зависимостей.

Можно запустить и в GitHub Codespaces с приватным портом 15173. [Подробная инструкция и команды тестирования](docs/development.md).

Для полного локального стека создайте `.env` по `.env.example`, задайте независимые секреты и параметры Telegram, затем выполните:

```bash
docker compose up -d --build --wait
```

Сайт откроется на http://127.0.0.1:5173. [Полное руководство по настройке и эксплуатации](docs/runtime-guide.md). Не публикуйте рабочие секреты, видео, базы и сессии.

## Дальнейшее развитие

Облачная бета с 31.12.2026 работает независимо от ноутбука. Перенос PostgreSQL и медиа, доступ по приглашениям, зашифрованная независимая копия и локальный AI worker проверены на рабочем контуре. После [PR №29](https://github.com/MellTok/MellTok/pull/29) успешно обработаны все 46 заданий текущей очереди, включая видео размером 269 МиБ. [CI main](https://github.com/MellTok/MellTok/actions/runs/52995674530) прошёл все восемь проверок, включая репетицию восстановления и release gate.

Перед оформлением выпуска осталось подтвердить первое автоматическое резервирование с выносом копии, расходы и полный сценарий PWA на реальных устройствах. Дальнейшие задачи: понятная регистрация, удобная двухфакторная защита и аватарки профиля.

[Цель проекта](docs/cloud-ai-goal.md) · [Актуальный статус Y0–Y10](docs/yandex-cloud-roadmap.md) · [План после запуска](docs/post-launch-roadmap.md) · [Этапы 31–45](docs/cloud-ai-plan.md)

## Документация

[Полный указатель документации](docs/README.md) · [Архив отчётов](docs/archive/README.md)

| Раздел | Содержание |
|---|---|
| [Разработка](docs/development.md) | Codespaces, локальное окружение и тесты |
| [Эксплуатация](docs/runtime-guide.md) | Запуск, авторизация, плеер, библиотека, импорт и мониторинг |
| [Безопасность](docs/security.md) · [Резервные копии](docs/recovery.md) | Защищённое развёртывание, сверка и восстановление |
| [Облачный профиль](docs/cloud-profile.md) · [Импорт медиа](docs/cloud-import.md) | Автономный режим, проверки загрузки и очередь ИИ |
| [Производительность](docs/performance.md) | Синтетическая нагрузка, измерения и воспроизводимые тесты |
| [Качество поиска](docs/search-quality.md) · [ИИ-разметка](docs/ai-quality.md) | Проверки точности и ограничения моделей |
| [Доступность](ACCESSIBILITY.md) · [Участие](CONTRIBUTING.md) · [Правила общения](CODE_OF_CONDUCT.md) | Работа с проектом и сообщения о проблемах |

**Безопасность и права:** [SECURITY.md](SECURITY.md) · [авторские права](LICENSE) · [лицензии компонентов](docs/licenses.md). Выпуск не означает прохождение внешнего аудита или разрешение на публичное распространение сторонних видео. Публичный доступ требует отдельной проверки.
