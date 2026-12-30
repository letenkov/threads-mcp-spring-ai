# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

[GitHub Project](https://github.com/users/letenkov/projects/13) · [Kanban](https://github.com/users/letenkov/projects/13/views/1) · [Releases · Релизы](https://github.com/users/letenkov/projects/13/views/2) · [Roadmap · График релизов](https://github.com/users/letenkov/projects/13/views/3)

**Current release · Текущая версия — [v0.12.0](releases/v0.12.0.md)**

The release priorities below are agreed. Dates and scope are open. Each implementation needs separate approval.

Приоритеты следующих версий согласованы. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

### [v0.12.0](releases/v0.12.0.md) · Threads API read resilience

One deadline covers owner verification and the main GET, including an eligible retry.
The server limits concurrency and retries, pauses failing tools and can share overlapping reads.

Сервер ограничивает время чтения, параллелизм и повторы. При частых сбоях
он приостанавливает отдельный инструмент. Объединение одновременных чтений включается явно.

[ADR 012](development/adr/012-api-resilience.md) · [План](development/api-resilience-plan.md) · [Замеры](development/api-resilience-load.md) · [Verification report · Проверки](development/v0.12.0-review.md)

### [v0.11.0](releases/v0.11.0.md) · Agent Loop Protection

All eight read tools block identical calls for 60 seconds after two matching eligible errors within 30 seconds. HTTP sessions of the same owner share this protection in one process.

Все восемь инструментов чтения блокируют одинаковый вызов на 60 секунд после двух одинаковых учитываемых ошибок за 30 секунд. Блокировка сохраняется при смене HTTP-сессии одного владельца в пределах процесса.

[ADR 010](development/adr/010-agent-loop-protection.md) · [Implementation plan · План](development/v0.11.0-plan.md) · [Verification report · Проверки](development/v0.11.0-review.md) · [Staging case · Разбор](cases/2026-12-28-chatgpt-session-loop.md)

### [v0.10.0](releases/v0.10.0.md) · Meta API quota protection

Sessions in one server process share cooldowns. Each Threads API request counts toward a local limit of 60 per rolling minute. A read can retry once on selected gateway failures.

Сессии одного процесса соблюдают общую паузу. Сервер ограничивает число запросов к Threads API до 60 за скользящую минуту. При отдельных ошибках шлюза чтение можно повторить один раз.

[Implementation plan · План](development/v0.10.0-plan.md) · [Verification report · Отчёт о проверках](development/v0.10.0-review.md)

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

Verify Trending Topics Foundations first. Reading the connected account’s replies is independent of permission to share trends with MCP clients.

Сначала проверяем техническую основу трендов. Чтение собственных ответов не зависит от решения о передаче трендов клиентам MCP.

### Release targets · Цели релизов

| Version | Goal | Цель |
|---|---|---|
| [v0.13.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/1) | Trending Topics Foundations | Проверить адаптер трендов без выдачи тем клиентам MCP |
| [v0.14.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/20) | Outgoing Replies | Читать свои ответы в разных обсуждениях |
| [v0.15.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/2) | Security Hardening | Проверить зависимости, образы, токены и изоляцию сессий |
| [v0.16.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/21) | Production Readiness | Проверить нагрузку, мониторинг и восстановление |
| [v1.0.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/3) | Stable MCP API | Зафиксировать стабильный API инструментов MCP |
| TBD | Test Kubernetes deployment and monitoring | Проверить развёртывание в Kubernetes и мониторинг |

### Open tasks · Открытые задачи

**WIP = 1.** Keep at most one issue in `In Progress` across all milestones. Before starting another issue, move completed work to `Done` or paused work back to `Todo`.

**WIP = 1.** На всей доске одновременно в работе не больше одной задачи. Перед началом следующей задачи переводим завершённую в `Done`, а отложенную возвращаем в `Todo`.

| Issue | Task · Задача | Status · Статус | Milestone · Версия |
|---|---|---|---|
| [#64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64) | Trending topics by country · Популярные темы по странам | Todo | — |
| [#79](https://github.com/letenkov/threads-mcp-spring-ai/issues/79) | Test trends and update guides · Проверить популярные темы и обновить инструкции | In Progress | v0.13.0 |
| [#169](https://github.com/letenkov/threads-mcp-spring-ai/issues/169) | [Investigate outgoing replies · Исследовать собственные ответы](research/meta-api-access.md#собственные-ответы) | Todo | v0.14.0 |
| [#172](https://github.com/letenkov/threads-mcp-spring-ai/issues/172) | Read outgoing replies · Реализовать чтение своих ответов | Todo | v0.14.0 |
| [#80](https://github.com/letenkov/threads-mcp-spring-ai/issues/80) | Review dependencies, images and isolation · Проверить зависимости, образы и изоляцию доступа | Todo | v0.15.0 |
| [#81](https://github.com/letenkov/threads-mcp-spring-ai/issues/81) | Test recovery under load · Проверить восстановление при нагрузке и сбоях Meta и Auth0 | Todo | v0.16.0 |
| [#82](https://github.com/letenkov/threads-mcp-spring-ai/issues/82) | Verify the stable MCP contract · Описать и проверить стабильный контракт MCP | Todo | v1.0.0 |
| [#83](https://github.com/letenkov/threads-mcp-spring-ai/issues/83) | Test Helm and Prometheus on Minikube · Проверить Helm и Prometheus в Minikube | Todo | — |
| [#84](https://github.com/letenkov/threads-mcp-spring-ai/issues/84) | Write deployment guides · Подготовить инструкции по развёртыванию | Todo | — |
| [#85](https://github.com/letenkov/threads-mcp-spring-ai/issues/85) | Explain repeated MCP calls · Разобрать повторы вызовов при смене сессии ChatGPT | Todo | — |
| [#159](https://github.com/letenkov/threads-mcp-spring-ai/issues/159) | Investigate Desktop locale detection · Исследовать передачу языка интерфейса Desktop | Todo | — |
| [#160](https://github.com/letenkov/threads-mcp-spring-ai/issues/160) | Localize Desktop publishing confirmations · Локализовать подтверждения публикации в Desktop | Todo | — |
| [#167](https://github.com/letenkov/threads-mcp-spring-ai/issues/167) | [Manage local profiles in Java · Управление профилями и запуск из JAR без Python](development/java-profile-cli.md) | Todo | — |

[Meta API findings · Тренды, поиск и собственные ответы](research/meta-api-access.md)

### Local profiles · Локальные профили

[Issue #164](https://github.com/letenkov/threads-mcp-spring-ai/issues/164) is closed. The Python launcher supports [named profiles](en/configuration.md#named-local-profiles). Java CLI support is planned separately in [#167](development/java-profile-cli.md).

Задача #164 закрыта. Загрузчик на Python поддерживает [именованные профили](ru/configuration.md#именованные-локальные-профили). Управление профилями через Java CLI запланировано отдельно в [#167](development/java-profile-cli.md).

### Keyword search · Поиск по ключевым словам

[Investigation #155](https://github.com/letenkov/threads-mcp-spring-ai/issues/155) found that local MCP preserved the API results. [Public search](en/tools.md#threads_search_posts) requires Meta approval of the app’s search permission.

По результатам [проверки #155](https://github.com/letenkov/threads-mcp-spring-ai/issues/155) локальный MCP сохранил выдачу API. Для [поиска по публикациям других авторов](ru/tools.md#threads_search_posts) Meta должна одобрить право поиска для приложения.

### v0.13.0 · Trending Topics Foundations · Техническая основа трендов

[Issue #64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64) proposes
`threads_get_trending_topics` for one country at a time. The
[API review](research/trending-topics.md) identified two prerequisites.
Confirm which MCP clients can meet Meta’s data handling restrictions and
design separate app token handling. [ADR 013](development/adr/013-trending-data.md)
proposes synthetic tests only until a supported client mode is confirmed.
The design task [#78](https://github.com/letenkov/threads-mcp-spring-ai/issues/78) is complete.
[ADR 014](development/adr/014-app-access-token.md) selects a dedicated App Access Token for the list endpoint.
There is no fallback to user credentials. The token reader and list adapter have passed fixture tests. No MCP tool is enabled for trends.
The reporter [retrieved US trends](research/trending-topics.md#внешняя-проверка-v0130)
with an existing long-lived user token in a dev/tester app without App Review.
The [integration plan](development/trending-integration-plan.md) keeps this option experimental.
[Direct API checks](research/trending-topics.md#проверка-app-access-token-на-api-meta) confirmed Bearer authentication with an App Access Token for all five countries. The [Java transport](development/trending-integration-plan.md#проверка-java-с-api-meta) also passed live checks for all five countries. Server diagnostics and client data handling still need verification. The [test plan](development/app-token-plan.md)
covers authorization failures and secret redaction. The initial scope is a list of topics only.

В [issue #64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64)
предложили инструмент `threads_get_trending_topics` для одной страны за запрос.
По итогам [проверки API](research/trending-topics.md) нужно уточнить,
какие MCP-клиенты могут соблюдать ограничения Meta на передачу и изменение
данных. В [ADR 013](development/adr/013-trending-data.md)
предлагаем ограничиться синтетическими тестами до подтверждения допустимого
режима. Проектирование завершено ([#78](https://github.com/letenkov/threads-mcp-spring-ai/issues/78)).
[ADR 014](development/adr/014-app-access-token.md) закрепляет выбор отдельного
App Access Token без переключения на пользовательский токен. Загрузчик и адаптер списка прошли тесты на фиктивных данных. Инструмент трендов выключен.
В отдельной тестовой сборке STDIO автор issue [получил темы для США](research/trending-topics.md#внешняя-проверка-v0130)
с долгоживущим пользовательским токеном в режиме dev/tester без App Review.
В [плане интеграции](development/trending-integration-plan.md) этот вариант остаётся экспериментальным.
[Прямые запросы к API](research/trending-topics.md#проверка-app-access-token-на-api-meta) подтвердили Bearer с App Access Token для всех пяти стран. [Транспорт Java](development/trending-integration-plan.md#проверка-java-с-api-meta) прошёл проверку с Meta для всех пяти стран. Осталось проверить диагностику сервера и условия обработки данных клиентом.
В [плане проверок](development/app-token-plan.md) разбираем
отказы авторизации и утечки секретов. В план входит только список тем.

**Acceptance (#79).** Test five countries, missing descriptions for Japan, empty lists,
invalid inputs, access denial, throttling and secret redaction on fixtures.
Verify that STDIO, Desktop and HTTP omit the tool and reject direct calls without
upstream requests. Document the limits in both languages. Keep #64 open until
a client mode satisfies ADR 013. The separate US preview does not qualify a mode.

**Критерии готовности (#79).** На фикстурах проверить пять стран, отсутствие описания
для Японии, пустой список, неверные аргументы, отказ в доступе, лимиты и защиту
секретов. В STDIO, Desktop и HTTP инструмент отсутствует, прямой вызов отклоняется
без запроса к Meta. Описать ограничения на двух языках. Оставить #64 открытой
до подтверждения допустимого режима по ADR 013. Проверки сборки для США для этого недостаточно.

### v0.14.0 · Outgoing Replies · Собственные ответы

[Research #169](research/meta-api-access.md#собственные-ответы) must establish permissions,
visibility and supported clients before implementation in #172. Read the connected
user’s replies across discussions via `GET /me/replies` with a user token.
No original post ID, app token or publishing permission is required by the proposed tool.

**Acceptance.** Verify one bounded page per call, cursor pagination, nested replies,
missing parents and empty results without per-item lookups. Test access denial,
throttling, timeouts, redaction and account isolation. Check supported catalogs
and publish English and Russian usage examples.

В [исследовании #169](research/meta-api-access.md#собственные-ответы) уточнить права,
видимость ответов и допустимые режимы до реализации #172. Инструмент читает
свои ответы в разных обсуждениях через `GET /me/replies` по токену пользователя.
Планируем обойтись без ID исходного поста, токена приложения и права публикации.

**Критерии готовности.** Проверить лимит и курсор одной страницы, вложенные ответы,
недоступных родителей и пустую выдачу без дополнительных запросов на каждый ответ.
Проверить отказ в доступе, лимиты, тайм-ауты, защиту секретов и изоляцию аккаунтов.
Сверить каталоги поддерживаемых режимов и добавить примеры на двух языках.

### Kubernetes and monitoring · Kubernetes и мониторинг

Deploy the HTTP image from GHCR to Minikube with a Helm chart. Start with one
replica because processes do not share quota state. Configure startup, readiness
and liveness probes. Expose request counts, errors and rate-limit events to Prometheus.

Развернуть HTTP-образ из GHCR в Minikube с помощью Helm-чарта. Начать с одной
реплики, поскольку процессы не разделяют состояние квот. Настроить проверки
запуска, готовности и работоспособности. Передавать в Prometheus число запросов,
ошибок и срабатываний ограничителя.

**Acceptance.** Install, restart, upgrade and roll back in Minikube. After each
step, verify authenticated reads against fixtures and check the metrics.

**Критерий готовности.** Проверить установку, перезапуск, обновление и откат
в Minikube. После каждого шага проверить чтение с авторизацией на тестовых
данных и сверить метрики.

### v0.15.0 · Security Hardening · Усиление безопасности

**Acceptance (#80).** Record dependency and image versions, findings and remediation.
Test token expiry and renewal with fixtures. Verify session isolation and confirm
that logs and metrics contain no secrets.

**Критерии готовности (#80).** Зафиксировать версии зависимостей и образов,
результаты аудита и меры устранения проблем. Проверить истечение и обновление
токенов на фикстурах, изоляцию сессий и отсутствие секретов в логах и метриках.

### v0.16.0 · Production Readiness · Готовность к эксплуатации

**Acceptance (#81).** Record a reproducible workload, latency, errors and recovery
time during simulated Meta and Auth0 outages. Verify monitoring detects failures
and recovery never replays writes, including those with unknown outcomes.

**Критерии готовности (#81).** Зафиксировать воспроизводимую нагрузку, задержки,
ошибки и время восстановления при имитации отказов Meta и Auth0. Проверить,
что мониторинг отражает сбои, а при восстановлении сервер не повторяет запись
даже при неизвестном результате.

### v1.0.0 · Stable MCP API · Стабильный API MCP

Document supported tools, input and output schemas, error codes and compatibility
rules. Update the tool reference and examples in both languages.

Зафиксировать список поддерживаемых инструментов, схемы входных и выходных данных,
коды ошибок и правила совместимости. Обновить справочник и примеры на обоих языках.

**Acceptance.** Compare the published schemas with `tools/list` for each transport
and access mode. Test upgrades and rollback over STDIO and Streamable HTTP.

**Критерий готовности.** Сверить опубликованные схемы с `tools/list` для каждого
транспорта и режима доступа. Проверить обновление и откат для STDIO и Streamable HTTP.

## Documentation in parallel · Документация параллельно с разработкой

Prepare a series of deployment guides for the project site, starting with the
network layout. Cover Ubuntu on Proxmox, DNS and MikroTik, TLS with Let's Encrypt,
installation from GHCR, Auth0 and ChatGPT, then Kubernetes after the Minikube tests.
Include verification commands and expected results. Adapt the guides for Habr
and share short summaries on Threads and Telegram.

Подготовить для сайта серию инструкций по развёртыванию. Начать со схемы сети,
затем разобрать Ubuntu на Proxmox, DNS и MikroTik, TLS с Let's Encrypt, установку
из GHCR, подключение ChatGPT через Auth0. После тестов в Minikube добавить
руководство по Kubernetes. В каждой статье привести команды проверки и ожидаемые
результаты. Подготовить версии для Хабра и короткие обзоры для Threads и Telegram.

### Architecture decision review · Актуализация ADR

The [ADR register](development/adr/README.md) records the review against v0.12.0.
Recheck affected decisions at the [release gate](development/testing.md#release-documentation-gate).

29 декабря 2026 года сверили ADR 001–008 с реализацией и отчётами.
Добавили [квоты и повторы](development/adr/009-meta-quota.md) и
[выпуск образов в GHCR](development/adr/011-ghcr-image.md). Обновили
[схемы](development/architecture.md). При подготовке следующих релизов
проверяем решения, затронутые изменениями.

### Why 779 tests missed an MCP retry loop · Почему 779 тестов не поймали зацикливание агента

Plan a standalone article for the project site and Habr. Compare the original
single-session test with the [staging evidence](cases/2026-12-28-chatgpt-session-loop.md).
Include a verified follow-up before publishing conclusions about the fix.

Рабочий заголовок — «779 тестов прошли. Почему ChatGPT всё равно трижды сходил за одним постом».

1. Открыть статью тремя одинаковыми ответами `NOT_FOUND` за 10,245 с.
2. Показать запуск Docker на Ubuntu в Proxmox, подключение ChatGPT через OAuth и безопасный откат.
3. Сравнить [локальную проверку](development/v0.11.0-review.md) с [диагностикой на стенде](cases/2026-12-28-chatgpt-session-loop.md). Объяснить, как смена сессии меняла ключ и почему тесты закрепляли эту логику.
4. Разобрать выбор между изоляцией сессий и общей историей владельца. Сопоставить вызовы MCP, проверки владельца и основные GET. Не выводить расход токенов из логов прокси.
5. Добавить команды, тестовый промпт и [сравнение двух сборок](cases/2026-12-28-chatgpt-session-loop.md). Показать, что после паузы на стенде чтение снова разрешено. Точную границу в 60 секунд проверили на фикстуре.

## Project support · Поддержка проекта

[Issue #143](https://github.com/letenkov/threads-mcp-spring-ai/issues/143) is complete. GitHub’s Sponsor button, both READMEs and the author section on both homepages link to [Boosty](https://boosty.to/letenkov). Support is optional. Boosty handles payments.

[Задача #143](https://github.com/letenkov/threads-mcp-spring-ai/issues/143) закрыта. Поддержать проект на [Boosty](https://boosty.to/letenkov) можно через кнопку Sponsor на GitHub, обе версии README и раздел «Об авторе» на сайте. Поддержка добровольная. Платежи обрабатывает Boosty.

## GitHub Discussions · Обсуждения на GitHub

[Join the pinned discussion](https://github.com/letenkov/threads-mcp-spring-ai/discussions/148) in General. Tell us which MCP client you use, what you automate and what would make setup easier.

[Присоединяйтесь к закреплённому обсуждению](https://github.com/letenkov/threads-mcp-spring-ai/discussions/148) в General. Расскажите на английском, каким MCP-клиентом пользуетесь, что автоматизируете и как упростить настройку.

## Deferred work · Отложенные задачи

**Video.** Both [Facebook draft experiments](research/chatgpt-desktop-media-publishing.md) ended with `ERROR` and reason `UNKNOWN`. Resume when a new delivery method or testable hypothesis is available. Object storage remains reserved for Enterprise and Cloud.

**Видео.** Оба [эксперимента с черновиками Facebook](research/chatgpt-desktop-media-publishing.md) завершились ошибкой `UNKNOWN`. Вернёмся к видео при появлении нового способа передачи MP4 или проверяемой гипотезы. Объектные хранилища оставляем для Enterprise и Cloud.

**Images.** The [v0.6.0 checks](development/v0.6.0-review.md) confirmed publication through the plugin and immediate availability after cleanup. The 24–48 hour check remains open.

**Изображения.** В [v0.6.0](development/v0.6.0-review.md) проверили публикацию через плагин и доступность изображения сразу после удаления временной копии. Осталось проверить доступность через 24–48 часов.

Native Windows storage, OS credential stores, OAuth account linking in Desktop
and localization of tool descriptions and prompts have no assigned release.

Нативное хранилище Windows, системные хранилища секретов, подключение аккаунта
через OAuth в Desktop и локализация описаний инструментов и промптов пока без привязки к версии.

## Project scope · Границы проекта

Keep one account per server process and preserve STDIO compatibility. Prefer existing Spring components.
No database, UI, embedded LLM or agent runtime. Review each milestone with test results before expanding scope.

Один аккаунт на процесс сервера. Сохраняем совместимость со STDIO и используем готовые компоненты Spring,
где это возможно. Без базы данных, UI, встроенной LLM и агентной архитектуры.
После каждого этапа рассматриваем результаты тестов и согласуем дальнейшие действия.
