# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

**Current release · Текущая версия — [v0.9.0](releases/v0.9.0.md)**

The release priorities below are agreed. Dates and scope are open. Each implementation needs separate approval.

Приоритеты следующих версий согласованы. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

### [v0.9.0](releases/v0.9.0.md) · Deployment

Run a single-owner, read-only MCP server with Docker Compose, HTTPS and OAuth. The owner verified all eight tools in ChatGPT Web.

Сервер для одного владельца можно развернуть с Docker Compose, HTTPS и OAuth. Владелец проверил все восемь инструментов чтения в ChatGPT Web.

[Implementation plan · План](development/v0.9.0-plan.md) · [Verification report · Отчёт о проверках](development/v0.9.0-review.md)

### [v0.8.2](releases/v0.8.2.md) · Code Quality & Refactoring

The 12 public tools keep their existing contracts. Maven now checks Java formatting, style and dependencies between server packages.

Контракты 12 публичных инструментов сохранены. Maven проверяет форматирование, стиль Java и зависимости между пакетами сервера.

[Implementation plan · План](development/v0.8.2-plan.md) · [Verification report · Отчёт о проверках](development/v0.8.2-review.md)

### [v0.8.1](releases/v0.8.1.md) · Tooling & Documentation

Check image connections from the terminal. Both README files list every public tool. Release builds use UTC for packaging and skip duplicate builds on stable tag pushes.

Проверка подключения для изображений перенесена в терминал. В обоих README перечислены все публичные инструменты. При сборке используется UTC. Отправка стабильного тега больше не запускает повторную полную сборку.

[Implementation plan · План](development/v0.8.1-plan.md) · [Verification report · Отчёт о проверках](development/v0.8.1-review.md)

### [v0.8.0](releases/v0.8.0.md) · Advanced Analytics

Compare shares and reposts, see clicks by URL and explore follower demographics in the existing insights tool.

В статистике появились переходы по ссылкам, демография подписчиков и отдельный показатель `shares` для постов.

[Implementation plan · План](development/v0.8.0-plan.md) · [Verification report · Отчёт о проверках](development/v0.8.0-review.md)

### [v0.7.0](releases/v0.7.0.md) · Search & Mentions

Search public posts by keyword or topic tag and list mentions of the connected profile. Results depend on the app's access.

Поиск публичных постов по словам или тегу темы и просмотр упоминаний подключённого профиля. Выдача зависит от прав приложения.

[Implementation plan · План](development/v0.7.0-plan.md) · [Verification report · Отчёт о проверках](development/v0.7.0-review.md)

### [v0.6.2](releases/v0.6.2.md) · Documentation Website

The [documentation site](https://letenkov.github.io/threads-mcp-spring-ai/en/) includes local search, installation guides and prompts you can copy. GitHub Pages serves the same guides maintained in this repository.

На [сайте документации](https://letenkov.github.io/threads-mcp-spring-ai/ru/) можно найти инструкцию по установке и скопировать примеры запросов. Сайт собирается из руководств в репозитории.

[Implementation plan · План](development/v0.6.2-plan.md) · [Verification report · Отчёт о проверках](development/v0.6.2-review.md)

### [v0.6.1](releases/v0.6.1.md) · Security & Compliance

Tool titles distinguish image simulation from live publishing. The plugin identifies its publisher and license. The privacy guides explain where account data and images go.

По названиям инструментов можно отличить имитацию от реальной публикации изображений. В плагине указаны издатель и лицензия. В политике конфиденциальности описано, куда передаются данные аккаунта и изображения.

[Implementation plan · План](development/v0.6.1-plan.md) · [Verification report · Отчёт о проверках](development/v0.6.1-review.md)

### [v0.6.0](releases/v0.6.0.md) · Desktop Image Publishing

[Preview one PNG or JPEG](en/images.md) and simulate publication offline.
Experimental live mode uses a temporary Facebook Page photo.

[Предпросмотр PNG и JPEG](ru/images.md) и автономная имитация публикации.
В сетевом режиме используется временная копия на странице Facebook.

[Verification report · Отчёт о проверках](development/v0.6.0-review.md)

### [v0.5.0](releases/v0.5.0.md) · Confirmed Desktop Publishing

The local Desktop plugin supports opt-in text posts and replies. Each write
requires a confirmation form. HTTP remains read-only. The owner completed
11 manual checks on macOS and verified the author field after a private
plugin update.

В локальном плагине Desktop можно включить публикацию текстовых постов и ответов.
Каждая отправка требует подтверждения в форме. HTTP доступен только для чтения.
Владелец прошёл 11 ручных проверок на macOS и проверил поле автора после
обновления приватного плагина.

[Publishing](en/publishing.md) · [Публикация](ru/publishing.md) ·
[Verification report · Отчёт о проверках](development/v0.5.0-review.md)

### [v0.4.0](releases/v0.4.0.md) · Local Threads MCP plugin

The [local ZIP](en/plugin-installation.md) runs six read tools in multiple
Codex sessions without a tunnel. Install Java 21 separately. One process
renews the shared token while the server is running.

[Локальный ZIP](ru/plugin-installation.md) предоставляет шесть инструментов
чтения в нескольких сеансах Codex без туннеля. Java 21 устанавливается отдельно.
Продлением общего токена занимается один из запущенных процессов.

[Verification report · Отчёт о проверках](development/v0.4.0-review.md) ·
[Release plan · План выпуска](development/v0.4.0-plan.md)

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

## Release priorities · Приоритеты релизов

Later version numbers are provisional.

Номера последующих версий предварительные.

### Meta API rate limits · Защита квоты Meta API

**Planned, version pending.** Limit outbound Meta API requests per quota across
sessions in the same server process. After HTTP 429 or an equivalent Graph API
quota error, respect `Retry-After` or use a bounded fallback delay. During the
pause, return `RATE_LIMITED` with the remaining `retryAfterSeconds` locally.
Never retry writes automatically.

**В плане, версия пока не назначена.** Ограничить частоту исходящих запросов к
Meta API по каждой квоте для всех сессий одного процесса. После HTTP 429 или
аналогичной ошибки квоты Graph API выдерживать паузу по `Retry-After`. Если
заголовок отсутствует или некорректен, использовать резервную паузу с верхней
границей. Во время паузы возвращать `RATE_LIMITED` и оставшееся время в
`retryAfterSeconds` локально. Операции записи автоматически не повторять.

**Acceptance.** Simulate a 60-second pause with a fake clock. Ten repeated calls
across two sessions must cause zero additional requests against that quota,
including owner checks. After expiry, the next read can proceed within the limit.

**Критерий готовности.** В тесте с управляемыми часами задать паузу 60 секунд.
Десять повторных вызовов из двух сессий за это время должны дать ноль новых
запросов к Meta по этой квоте, включая проверки владельца. После паузы следующий
запрос чтения проходит в пределах лимита.

### Release targets · Цели релизов

| Version | Goal and acceptance | Цель и критерий готовности |
|---|---|---|
| v1.0.0 | **Stable API.** Document supported tool schemas and compatibility rules. Verify upgrades, rollback and both transports. | **Стабильный API.** Зафиксировать схемы инструментов и правила совместимости. Проверить обновление, откат и оба транспорта. |

## Deferred work · Отложенные задачи

**Video.** Both [Facebook draft experiments](research/chatgpt-desktop-media-publishing.md) ended with `ERROR` and reason `UNKNOWN`. Resume when a new delivery method or testable hypothesis is available. Object storage remains reserved for Enterprise and Cloud.

**Видео.** Оба [эксперимента с черновиками Facebook](research/chatgpt-desktop-media-publishing.md) завершились ошибкой `UNKNOWN`. Вернёмся к видео при появлении нового способа передачи MP4 или проверяемой гипотезы. Объектные хранилища оставляем для Enterprise и Cloud.

**Images.** The [v0.6.0 checks](development/v0.6.0-review.md) confirmed publication through the plugin and immediate availability after cleanup. The 24–48 hour check remains open.

**Изображения.** В [v0.6.0](development/v0.6.0-review.md) проверили публикацию через плагин и доступность изображения сразу после удаления временной копии. Осталось проверить доступность через 24–48 часов.

Native Windows storage, OS credential stores and OAuth account linking in Desktop have no assigned release.

Нативное хранилище Windows, системные хранилища секретов и подключение аккаунта через OAuth в Desktop пока без привязки к версии.

## Project scope · Границы проекта

Keep one account per server process and preserve STDIO compatibility. Prefer existing Spring components.
No database, UI, embedded LLM or agent runtime. Review each milestone with test results before expanding scope.

Один аккаунт на процесс сервера. Сохраняем совместимость со STDIO и используем готовые компоненты Spring,
где это возможно. Без базы данных, UI, встроенной LLM и агентной архитектуры.
После каждого этапа рассматриваем результаты тестов и согласуем дальнейшие действия.
