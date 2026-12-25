# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

**Current release · Текущая версия — [v0.6.1](releases/v0.6.1.md)**

The release priorities below are agreed. Dates and scope are open. Each implementation needs separate approval.

Приоритеты следующих версий согласованы. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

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

[Media research · Исследование публикации медиа](research/chatgpt-desktop-media-publishing.md) ·
[Local file access · Проект ADR 005](development/adr/005-desktop-media-access.md) ·
[Image publishing · Проект ADR 006](development/adr/006-desktop-image-publishing.md) ·
[Implementation plan · План v0.6.0](development/v0.6.0-plan.md)

Video delivery is the next research priority. Object storage remains reserved for Enterprise and Cloud.
Version numbers after v0.7.0 are provisional.

Следующий этап — исследование передачи видео. Объектные хранилища оставляем для Enterprise и Cloud.
Номера версий после v0.7.0 предварительные.

| Version | Goal and acceptance | Цель и критерий готовности |
|---|---|---|
| v0.7.0 | **Video.** Find a way to deliver a compatible MP4 without S3 or a tunnel. Verify processing, confirmed publication and playback. Both Facebook draft tests returned `ERROR` with reason `UNKNOWN`. | **Видео.** Найти способ передать совместимый MP4 без S3 и туннеля. Проверить обработку, публикацию с подтверждением и воспроизведение. Оба теста с черновиками Facebook завершились ошибкой `UNKNOWN`. |
| v0.8.0 | **Search and mentions.** Check API availability and permissions. Verify pagination, empty results and denied access. | **Поиск и упоминания.** Уточнить доступность API и права. Проверить постраничную выдачу, пустые результаты и отказ в доступе. |
| v0.9.0 | **More insights.** Confirm available metrics and time ranges with Meta. Test missing values separately from zeroes. | **Расширенная аналитика.** Уточнить доступные метрики и интервалы Meta. Проверить различие между отсутствующим значением и нулём. |
| v0.10.0 | **Deployment.** Verify Docker and Compose setup on a clean host, HTTPS, OAuth sign-in and renewal. Check proxy limits and logs. Document rollback. | **Развёртывание.** Проверить запуск через Docker и Compose на чистом хосте, HTTPS, вход и продление доступа через OAuth. Проверить лимиты и логи прокси. Описать откат. |
| v1.0.0 | **Stable API.** Document supported tool schemas and compatibility rules. Verify upgrades, rollback and both transports. | **Стабильный API.** Зафиксировать схемы инструментов и правила совместимости. Проверить обновление, откат и оба транспорта. |

The standalone image experiment passed the immediate check after deletion.
The delayed check and plugin integration are pending. Before release, verify
that cancellation prevents upload, an uncertain result never triggers another
post and a cleanup failure is reported separately from publication.

В отдельном эксперименте изображение осталось доступным сразу после удаления
копии. Отложенная проверка и интеграция в плагин ещё впереди. До релиза проверим,
что при отказе файл не отправляется, неизвестный исход не приводит к повторной
публикации, а о сбое удаления копии пользователь узнаёт отдельно.

Native Windows storage, OS credential stores and OAuth account linking in Desktop have no assigned release.

Нативное хранилище Windows, системные хранилища секретов и подключение аккаунта через OAuth в Desktop пока без привязки к версии.

## Website proposal · Предложение по сайту

Consider GitHub Pages at `https://letenkov.github.io/threads-mcp-spring-ai/` for a bilingual project page with installation instructions, examples, release downloads, privacy and security links. Reuse the existing documentation. Decide on deployment separately and keep the repository as the homepage until the site is live.

Рассмотреть GitHub Pages для двуязычной страницы проекта с установкой, примерами, ссылками на релизы, политику конфиденциальности и правила безопасности. Использовать существующую документацию. Публикацию согласовать отдельно. До запуска сайта домашней страницей остаётся репозиторий.

## Project scope · Границы проекта

Keep one account per server process and preserve STDIO compatibility. Prefer existing Spring components.
No database, UI, embedded LLM or agent runtime. Review each milestone with test results before expanding scope.

Один аккаунт на процесс сервера. Сохраняем совместимость со STDIO и используем готовые компоненты Spring,
где это возможно. Без базы данных, UI, встроенной LLM и агентной архитектуры.
После каждого этапа рассматриваем результаты тестов и согласуем дальнейшие действия.
