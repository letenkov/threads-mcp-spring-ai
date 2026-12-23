# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

**Current release · Текущая версия — [v0.2.0](releases/v0.2.0.md)**

Future versions are proposals for review. Dates and scope are open. Each implementation needs separate approval.

Будущие версии предложены для обсуждения. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

### [v0.2.0](releases/v0.2.0.md) · Streamable HTTP

STDIO remains the default. The optional HTTP profile exposes six read tools for one owner.
ChatGPT reads were verified through OpenAI Tunnel with a temporary JWT. Public HTTPS and
sign-in through an external OAuth provider still need verification. Publishing requires STDIO.

По умолчанию используется STDIO. Через HTTP одному владельцу доступны шесть инструментов чтения.
Чтение в ChatGPT проверено через OpenAI Tunnel с временным JWT. Публичный HTTPS и вход через
внешнего провайдера OAuth ещё предстоит проверить. Публикация доступна только по STDIO.

[HTTP setup](en/streamable-http.md) · [Настройка HTTP](ru/streamable-http.md) ·
[OpenAI Tunnel](en/openai-tunnel.md) · [Туннель для ChatGPT](ru/openai-tunnel.md) ·
[Acceptance criteria · Критерии приёмки](development/v0.2.0-plan.md)

### [v0.1.0](releases/v0.1.0.md) · STDIO

One local Threads account, six read tools and two optional tools for text posts and replies.
The client must confirm the account, exact text and target before each write.

Один локальный аккаунт Threads, шесть инструментов чтения и два опциональных инструмента для постов и ответов.
Перед каждой записью клиент должен запросить подтверждение аккаунта, точного текста и адресата.

## Planned · Ближайшие предложения

### v0.3.0 · Threads token management / Управление токеном Threads

| English | Русский |
|---|---|
| **Goal.** Keep access to Threads when a token approaches expiry. | **Цель.** Сохранить доступ к Threads при приближении срока истечения токена. |
| **First step.** Check Meta’s exchange and renewal rules against Spring Security capabilities. Document the design, risks and tests before coding. | **Первый шаг.** Сопоставить правила обмена и продления токенов Meta с возможностями Spring Security. До разработки согласовать архитектуру, риски и тесты. |
| **Scope.** Exchange a short-lived token, refresh a long-lived token before expiry and store it securely across restarts. Keep manual configuration and never rewrite `.env`. | **Объём работ.** Обменивать краткосрочный токен, заранее продлевать долгосрочный и безопасно сохранять его между запусками. Сохранить ручную настройку без перезаписи `.env`. |
| **Acceptance.** Concurrent requests trigger one refresh. After restart, a profile read succeeds with the updated token over STDIO and through the HTTP tunnel. Revoked access produces an actionable error. Logs and MCP responses contain no secrets. | **Приёмка.** При параллельных запросах токен обновляется один раз. После перезапуска профиль читается с новым токеном по STDIO и через HTTP-туннель. При отзыве доступа пользователь получает понятную ошибку. В логах и ответах MCP нет секретов. |

This work covers the server’s access to Meta. Client authentication for HTTP remains separate.

Эта задача касается доступа сервера к Meta. Авторизация клиента при подключении по HTTP остаётся отдельной задачей.

### v0.4.0 · ChatGPT plugin package / Пакет для ChatGPT

| English | Русский |
|---|---|
| **Goal.** Simplify setup for a private ChatGPT connection to the existing MCP server. | **Цель.** Упростить подключение существующего MCP-сервера к ChatGPT для личного использования. |
| **First step.** Verify the current OpenAI package format and manual import in the target workspace. If ZIP import is unavailable, revisit distribution before implementing it. | **Первый шаг.** Проверить актуальный формат пакета OpenAI и ручной импорт в целевом рабочем пространстве. Если импорт ZIP недоступен, пересмотреть способ распространения до разработки. |
| **Scope.** Reuse Streamable HTTP and existing authentication. Build and validate the package locally and in GitHub Actions. Public catalog submission is out of scope. | **Объём работ.** Использовать готовый Streamable HTTP и действующую авторизацию. Собирать и проверять пакет локально и в GitHub Actions. Публикация в публичном каталоге не входит в задачу. |
| **Acceptance.** A stable GitHub Release includes a secret-free ZIP matching the release version and its SHA-256 file. A user can follow the guide, import the package and call a read tool. | **Приёмка.** К стабильному релизу GitHub автоматически прикрепляются ZIP без секретов с версией релиза и файл SHA-256. Пользователь по инструкции импортирует пакет и вызывает инструмент чтения. |

## Backlog · Идеи для исследования

Version numbers indicate a possible sequence. Each item depends on the checks below.

Номера версий показывают возможную последовательность. Для каждой идеи сначала проверим условия реализации.

| Version | Goal and acceptance | Цель и критерий готовности |
|---|---|---|
| v0.5.0 | **Publishing from ChatGPT.** Verify owner authentication, separate write permissions and client confirmation of the account, exact text and target. Keep HTTP read-only until confirmed. Never retry a write automatically. | **Публикация из ChatGPT.** Проверить вход владельца, отдельные права записи и подтверждение аккаунта, текста и адресата в клиенте. До этого сохранить HTTP только для чтения. Запись автоматически не повторять. |
| v0.6.0 | **Deployment.** Verify Docker and Compose setup on a clean host, HTTPS, OAuth sign-in and renewal. Check proxy limits and logs. Document rollback. | **Развёртывание.** Проверить запуск через Docker и Compose на чистом хосте, HTTPS, вход и продление доступа через OAuth. Проверить лимиты и логи прокси. Описать откат. |
| v0.7.0 | **Images and video.** Confirm Meta supports the required formats and permissions. Test publication with explicit approval and safe handling of processing failures. | **Изображения и видео.** Уточнить форматы и разрешения Meta. Проверить публикацию с явным подтверждением и обработку сбоев при подготовке медиа. |
| v0.8.0 | **Search and mentions.** Check API availability and permissions. Verify pagination, empty results and denied access. | **Поиск и упоминания.** Уточнить доступность API и права. Проверить постраничную выдачу, пустые результаты и отказ в доступе. |
| v0.9.0 | **More insights.** Confirm available metrics and time ranges with Meta. Test missing values separately from zeroes. | **Расширенная аналитика.** Уточнить доступные метрики и интервалы Meta. Проверить различие между отсутствующим значением и нулём. |
| v1.0.0 | **Stable API.** Document supported tool schemas and compatibility rules. Verify upgrades, rollback and both transports. | **Стабильный API.** Зафиксировать схемы инструментов и правила совместимости. Проверить обновление, откат и оба транспорта. |

## Project scope · Границы проекта

Keep one account per server process and preserve STDIO compatibility. Prefer existing Spring components.
No database, UI, embedded LLM or agent runtime. Review each milestone with test results before expanding scope.

Один аккаунт на процесс сервера. Сохраняем совместимость со STDIO и используем готовые компоненты Spring,
где это возможно. Без базы данных, UI, встроенной LLM и агентной архитектуры.
После каждого этапа рассматриваем результаты тестов и согласуем дальнейшие действия.
