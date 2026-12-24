# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

**Current release · Текущая версия — [v0.3.0](releases/v0.3.0.md)**

Future versions are proposals for review. Dates and scope are open. Each implementation needs separate approval.

Будущие версии предложены для обсуждения. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

### [v0.3.0](releases/v0.3.0.md) · Threads token management

One account can use [optional token renewal](en/configuration.md#managed-tokens)
and private file storage across restarts. Manual mode remains the default.
Renewal was verified with synthetic credentials. ChatGPT read a profile in manual mode.

Для одного аккаунта можно включить [продление токена](ru/configuration.md#управление-токеном)
и хранение в приватном файле между запусками. По умолчанию действует ручной режим.
Продление проверено на тестовых данных. Чтение профиля в ChatGPT проверено в ручном режиме.

[Verification report · Отчёт о проверках](development/v0.3.0-review.md) ·
[Acceptance criteria · Критерии приёмки](development/v0.3.0-plan.md)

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

## In development · В разработке

### v0.4.0 · Threads MCP

[Release plan · План выпуска](development/v0.4.0-plan.md) · [Architecture](development/architecture.md#threads-mcp-desktop-plugin-for-v040)

| English | Русский |
|---|---|
| **Package.** One local `threads-mcp` ZIP bundles the Spring AI JAR and exposes six read tools over STDIO. Users install Java 21 separately. | **Пакет.** Один локальный ZIP `threads-mcp` содержит JAR Spring AI и предоставляет шесть инструментов чтения через STDIO. Пользователь устанавливает Java 21 отдельно. |
| **First launch.** Verify the owner of a long-lived token, initialize private v2 storage and remove the bootstrap token from the settings file. One process handles renewal across sessions. | **Первый запуск.** Проверить владельца долгосрочного токена, создать приватное хранилище v2 и убрать исходный токен из настроек. Продлением для всех сеансов занимается один процесс. |
| **Platforms.** macOS is the primary acceptance target. Verify Linux on a compatible local POSIX filesystem before claiming support. Native Windows shared storage is out of scope. | **Платформы.** Основная приёмка проходит на macOS. Поддержку Linux подтверждаем после проверки на совместимой локальной файловой системе POSIX. Нативное хранилище Windows вне объёма версии. |
| **Compatibility.** Keep direct JAR use and Streamable HTTP available separately. Local installation requires no tunnel or HTTP service. | **Совместимость.** Сохранить отдельные способы запуска JAR и Streamable HTTP. Локальная установка обходится без туннеля и HTTP-сервиса. |
| **Acceptance.** Verify import, restart, reads, renewal, update and recovery. CI validates the package and automatically attaches the versioned ZIP and SHA-256 to the approved stable GitHub Release. | **Приёмка.** Проверить импорт, перезапуск, чтение, продление, обновление и восстановление. CI проверяет пакет и автоматически прикрепляет ZIP с версией и SHA-256 к согласованному стабильному релизу GitHub. |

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

Native Windows storage, OS credential stores and OAuth account linking in Desktop have no assigned release.

Нативное хранилище Windows, системные хранилища секретов и подключение аккаунта через OAuth в Desktop пока без привязки к версии.

## Project scope · Границы проекта

Keep one account per server process and preserve STDIO compatibility. Prefer existing Spring components.
No database, UI, embedded LLM or agent runtime. Review each milestone with test results before expanding scope.

Один аккаунт на процесс сервера. Сохраняем совместимость со STDIO и используем готовые компоненты Spring,
где это возможно. Без базы данных, UI, встроенной LLM и агентной архитектуры.
После каждого этапа рассматриваем результаты тестов и согласуем дальнейшие действия.
