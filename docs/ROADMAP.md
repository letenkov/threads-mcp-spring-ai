# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

**Current release · Текущая версия — [v0.8.0](releases/v0.8.0.md)**

The release priorities below are agreed. Dates and scope are open. Each implementation needs separate approval.

Приоритеты следующих версий согласованы. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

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

| Version | Goal and acceptance | Цель и критерий готовности |
|---|---|---|
| v0.9.0 | **Deployment.** Verify Docker and Compose setup on a clean host, HTTPS, OAuth sign-in and renewal. Check proxy limits and logs. Document rollback. | **Развёртывание.** Проверить запуск через Docker и Compose на чистом хосте, HTTPS, вход и продление доступа через OAuth. Проверить лимиты и логи прокси. Описать откат. |
| v1.0.0 | **Stable API.** Document supported tool schemas and compatibility rules. Verify upgrades, rollback and both transports. | **Стабильный API.** Зафиксировать схемы инструментов и правила совместимости. Проверить обновление, откат и оба транспорта. |

## Deferred work · Отложенные задачи

**Image connection diagnostics after v0.8.0 · Диагностика подключения после v0.8.0**

Replace the live Desktop tool `threads_check_image_connection` with the owner command `java -jar threads-mcp-spring-ai.jar --check-image-connection`. Keep the existing tool in v0.8.0.

- After owner confirmation, verify the Threads profile and Facebook Page using local credentials. Stop on the first failure and report the stage without exposing secrets. Do not read an image, upload, publish or change the journal.
- Keep both identity checks in `threads_publish_image` before upload. Test that either mismatch blocks the upload.
- Update the Desktop skill, both language guides, release notes and catalog tests. With the current feature set, expect eight default reads and at most 12 Desktop tools instead of 13.

После v0.8.0 заменить инструмент Desktop `threads_check_image_connection` в режиме live командой владельца `java -jar threads-mcp-spring-ai.jar --check-image-connection`. В v0.8.0 сохранить инструмент.

- После подтверждения владельца проверить профиль Threads и страницу Facebook с локальными учётными данными. При первой ошибке остановиться и указать этап без раскрытия секретов. Не читать изображение, не загружать файлы, не публиковать и не менять журнал.
- Сохранить обе проверки в `threads_publish_image` перед загрузкой. Тестами подтвердить, что несовпадение любого ID блокирует загрузку.
- Обновить навык Desktop, инструкции на обоих языках, примечания к выпуску и тесты каталога. При текущем наборе функций останутся восемь инструментов чтения по умолчанию и максимум 12 инструментов Desktop вместо 13.

**README tool coverage after v0.8.8 · Полнота README после v0.8.8**

Both [English](../README.md) and [Russian](../README.ru.md) tables list 10 of 13 public tools in v0.7.0. Document `threads_prepare_image` and `threads_publish_image` for [Desktop images](en/images.md) in simulation and live mode. Include `threads_check_image_connection` only while the live catalog exposes it. After migration, link to the CLI guide. Add a pre-release check of both tables against the combined `tools/list` results for supported configurations. Distinguish default reads and exclude `threads_bootstrap_ping`.

В таблицах [README.md](../README.md) и [README.ru.md](../README.ru.md) перечислены 10 из 13 публичных инструментов v0.7.0. Описать `threads_prepare_image` и `threads_publish_image` для [изображений в Desktop](ru/images.md) в режимах имитации и live. Указывать `threads_check_image_connection` только пока он доступен в каталоге live. После переноса дать ссылку на инструкцию CLI. Добавить в проверку перед выпуском сверку обеих таблиц с объединёнными результатами `tools/list` для поддерживаемых конфигураций. Отдельно обозначить инструменты чтения по умолчанию. Исключить `threads_bootstrap_ping`.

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
