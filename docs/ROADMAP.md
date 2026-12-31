# Roadmap · План развития

[Documentation · Документация](README.md) · [Changelog](../CHANGELOG.md) · [History · Архив](archive/README.md)

[GitHub Project](https://github.com/users/letenkov/projects/13) · [Kanban](https://github.com/users/letenkov/projects/13/views/1) · [Releases · Релизы](https://github.com/users/letenkov/projects/13/views/2) · [Roadmap · График релизов](https://github.com/users/letenkov/projects/13/views/3)

**Current release · Текущая версия — [v0.15.0](releases/v0.15.0.md)**

The release priorities below are agreed. Dates and scope are open. Each implementation needs separate approval.

Приоритеты следующих версий согласованы. Сроки и состав релизов открыты. Начало реализации согласуем отдельно.

## Released · Выпущено

### [v0.15.0](releases/v0.15.0.md) · Security Hardening

Updated runtime libraries and tested token renewal, session isolation and secret handling.
The MCP tool catalog and configuration are unchanged.

Обновили библиотеки и проверили обновление токенов, изоляцию сессий и защиту
секретов в диагностике. Каталог инструментов и настройки MCP сохранились.

[Plan · План](development/v0.15.0-plan.md) · [Verification · Проверки](development/v0.15.0-review.md) · [Milestone](https://github.com/letenkov/threads-mcp-spring-ai/milestone/2)

### [v0.14.0](releases/v0.14.0.md) · Outgoing Replies

Find your own replies across discussions with `threads_get_my_replies` in STDIO and Desktop.
HTTP retains eight read tools.

В STDIO и Desktop можно найти свои ответы в разных обсуждениях без ID исходного поста.
Каталог HTTP сохранил восемь инструментов чтения.

[Research #169](research/outgoing-replies.md) · [Implementation #172](https://github.com/letenkov/threads-mcp-spring-ai/issues/172) · [Verification](development/v0.14.0-review.md) · [Milestone](https://github.com/letenkov/threads-mcp-spring-ai/milestone/20)

### [v0.13.0](releases/v0.13.0.md) · Trending Topics Foundations

Local STDIO and Desktop can opt into country trends with a separate App Access Token.
HTTP retains eight reads. Named profiles isolate local accounts in separate processes.

В STDIO и Desktop можно включить тренды по стране с отдельным токеном приложения.
В HTTP остаются восемь инструментов чтения. Именованные профили разделяют аккаунты по процессам.

[Plan](development/v0.13.0-plan.md) · [Verification](development/v0.13.0-review.md) · [#64](https://github.com/letenkov/threads-mcp-spring-ai/issues/64) · [#179](https://github.com/letenkov/threads-mcp-spring-ai/issues/179) · [#79](https://github.com/letenkov/threads-mcp-spring-ai/issues/79) · [ADR 013](development/adr/013-trending-data.md) · [ADR 014](development/adr/014-app-access-token.md)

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

### Release targets · Цели релизов

| Version | Goal | Цель |
|---|---|---|
| [v0.16.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/24) | Local Profile Management | Управлять локальными профилями и запускать выбранный аккаунт из JAR без Python |
| [v0.17.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/21) | Observability & Monitoring | Настроить Prometheus, дашборд Grafana и оповещения |
| [v0.18.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/22) | Kubernetes & Helm | Развернуть HTTP-сервер в Minikube и проверить обновление и откат |
| [v0.19.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/23) | Production Readiness | Сравнить JAR, Docker и Kubernetes под нагрузкой и при сбоях |
| [v1.0.0](https://github.com/letenkov/threads-mcp-spring-ai/milestone/3) | Stable MCP API | Зафиксировать стабильный API инструментов MCP |

### Open tasks · Открытые задачи

**WIP = 1.** Keep at most one issue in `In Progress` across all milestones. Before starting another issue, move completed work to `Done` or paused work back to `Todo`.

**WIP = 1.** На всей доске одновременно в работе не больше одной задачи. Перед началом следующей задачи переводим завершённую в `Done`, а отложенную возвращаем в `Todo`.

| Issue | Task · Задача | Status · Статус | Milestone · Версия |
|---|---|---|---|
| [#167](https://github.com/letenkov/threads-mcp-spring-ai/issues/167) | [Manage local profiles in Java · Управление профилями и запуск из JAR без Python](development/java-profile-cli.md) | Todo | v0.16.0 |
| [#210](https://github.com/letenkov/threads-mcp-spring-ai/issues/210) | Desktop publish rejection diagnostics · Диагностика отказа Meta при публикации | In Progress | v0.16.0 |
| [#205](https://github.com/letenkov/threads-mcp-spring-ai/issues/205) | Isolated STDIO startup · Запуск STDIO с выбранным профилем | Todo | v0.16.0 |
| [#201](https://github.com/letenkov/threads-mcp-spring-ai/issues/201) | Python compatibility · Совместимость с Python и инструкции | Todo | v0.16.0 |
| [#206](https://github.com/letenkov/threads-mcp-spring-ai/issues/206) | Release acceptance · Приёмочные проверки и отчёт | Todo | v0.16.0 |
| [#194](https://github.com/letenkov/threads-mcp-spring-ai/issues/194) | Export metrics and test alerts · Подключить экспорт метрик и проверить оповещения | Todo | v0.17.0 |
| [#83](https://github.com/letenkov/threads-mcp-spring-ai/issues/83) | Deploy with Helm · Проверить Helm-чарт в Minikube | Todo | v0.18.0 |
| [#81](https://github.com/letenkov/threads-mcp-spring-ai/issues/81) | Compare load and recovery · Сравнить нагрузку и восстановление | Todo | v0.19.0 |
| [#197](https://github.com/letenkov/threads-mcp-spring-ai/issues/197) | Standalone JAR baseline · Измерить JAR без Docker | Todo | v0.19.0 |
| [#198](https://github.com/letenkov/threads-mcp-spring-ai/issues/198) | Docker benchmark · Проверить один контейнер | Todo | v0.19.0 |
| [#199](https://github.com/letenkov/threads-mcp-spring-ai/issues/199) | Kubernetes benchmark · Проверить одну реплику в Minikube | Todo | v0.19.0 |
| [#200](https://github.com/letenkov/threads-mcp-spring-ai/issues/200) | Comparison and resource guidance · Сравнить результаты и подобрать ресурсы | Todo | v0.19.0 |
| [#82](https://github.com/letenkov/threads-mcp-spring-ai/issues/82) | Verify the stable MCP contract · Описать и проверить стабильный контракт MCP | Todo | v1.0.0 |
| [#195](https://github.com/letenkov/threads-mcp-spring-ai/issues/195) | Investigate shared quotas and loop protection · Изучить общие квоты и защиту от повторов между репликами | Todo | — |
| [#84](https://github.com/letenkov/threads-mcp-spring-ai/issues/84) | Write deployment guides · Подготовить инструкции по развёртыванию | Todo | — |
| [#85](https://github.com/letenkov/threads-mcp-spring-ai/issues/85) | Explain repeated MCP calls · Разобрать повторы вызовов при смене сессии ChatGPT | Todo | — |
| [#159](https://github.com/letenkov/threads-mcp-spring-ai/issues/159) | Investigate Desktop locale detection · Исследовать передачу языка интерфейса Desktop | Todo | — |
| [#160](https://github.com/letenkov/threads-mcp-spring-ai/issues/160) | Localize Desktop publishing confirmations · Локализовать подтверждения публикации в Desktop | Todo | — |

[Meta API findings · Тренды, поиск и собственные ответы](research/meta-api-access.md)

### Keyword search · Поиск по ключевым словам

[Investigation #155](https://github.com/letenkov/threads-mcp-spring-ai/issues/155) found that local MCP preserved the API results. [Public search](en/tools.md#threads_search_posts) requires Meta approval of the app’s search permission.

По результатам [проверки #155](https://github.com/letenkov/threads-mcp-spring-ai/issues/155) локальный MCP сохранил выдачу API. Для [поиска по публикациям других авторов](ru/tools.md#threads_search_posts) Meta должна одобрить право поиска для приложения.

### v0.16.0 · Local Profile Management · Управление локальными профилями

[ADR 015 · Accepted](development/adr/015-local-profile-management.md)

Bug fix [#210](https://github.com/letenkov/threads-mcp-spring-ai/issues/210) distinguishes a Desktop publish rejection from a local validation error.
Исправление #210 позволит отличить отказ Meta при публикации в Desktop от ошибки локальной проверки текста.

The Python launcher already supports [named profiles](en/configuration.md#named-local-profiles).
Stages [#202–204](development/v0.16.0-review.md) added a strict settings reader, per-name process locks and Java CLI commands.

[Task #167](development/java-profile-cli.md) tracks profile management in the Java 21 JAR.
Plan for one account per STDIO process, with no account switching during a session.

Загрузчик Python уже поддерживает [именованные профили](ru/configuration.md#именованные-локальные-профили).
В рамках [#167](development/java-profile-cli.md) добавили команды управления профилями из JAR на Java 21 (#204).
На каждый аккаунт запускается отдельный процесс STDIO без переключения внутри сессии.

[#201](https://github.com/letenkov/threads-mcp-spring-ai/issues/201) covers Python launcher compatibility, fixture tests and both setup guides.
В #201 обновим загрузчик Python, тесты совместимости и инструкции на обоих языках.

**Acceptance (#167).** Test profile create, list, update, confirmed deletion and
startup with `--profile work` without Python. Verify file compatibility with the
Python launcher, account isolation and rejection of invalid profiles without fallback.

**Критерии готовности (#167).** Без Python проверить создание, просмотр списка,
обновление, удаление с подтверждением и запуск с `--profile work`. Проверить
совместимость файлов с загрузчиком Python, изоляцию аккаунтов и отказ при ошибке
профиля без подстановки чужих учётных данных.

### v0.17.0 · Observability & Monitoring · Мониторинг и оповещения

Connect existing Micrometer meters to an opt-in Prometheus registry. Protect
the scrape endpoint on the existing HTTP server. Keep STDIO free of HTTP ports.
Show calls, latency, tool errors, quota and loop rejections in Grafana.

Подключить существующие метрики Micrometer к Prometheus по явной настройке.
Ограничить доступ к метрикам на существующем HTTP-сервере. В STDIO порты
не открывать. Отобразить в Grafana вызовы, задержки, ошибки инструментов,
отказы по квоте и блокировки повторов.

**Acceptance (#194).** Test standalone Java and Docker with export on and off.
Check access control, bounded labels and absence of secrets and session IDs.
Simulate failures and rate limits to verify alert firing and recovery.

**Критерии готовности (#194).** Проверить JAR и Docker с включённым и выключенным
экспортом. Проверить доступ, ограниченный набор значений меток и отсутствие
секретов и идентификаторов сессий. На тестовых данных вызвать ошибки и превышение
лимитов, проверить срабатывание и снятие оповещений.

### v0.18.0 · Kubernetes & Helm

Deploy the HTTP image from GHCR by digest with a Helm chart on Minikube.
Use one replica while quotas and loop protection are process-local.
Keep credentials outside the chart and its values.

Развернуть HTTP-образ из GHCR по digest с помощью Helm-чарта в Minikube.
Начать с одной реплики, пока каждый процесс отдельно учитывает квоты и повторы.
Хранить секреты вне чарта и его параметров.

**Acceptance (#83).** Test install, restart, upgrade and rollback. After each step,
check startup, readiness and liveness probes and authenticated reads against fixtures.
Verify protected metrics collection and dashboards from #194 after every step.
Test alert firing and recovery in Minikube.

**Критерии готовности (#83).** Проверить установку, перезапуск, обновление и откат.
После каждого шага проверить пробы запуска, готовности и работоспособности,
а также чтение с авторизацией на тестовых данных. После каждого шага
сверить защищённый сбор метрик и дашборды из #194. Проверить срабатывание
и снятие оповещений в Minikube.

### v0.19.0 · Production Readiness · Готовность к эксплуатации

[Test plan and report template · План и шаблон отчёта](development/v0.19.0-plan.md)

Run one k6 scenario against the standalone Java 21 JAR, Docker and Kubernetes
on Minikube. Match the JAR checksum, resource limits and fixtures across single
instances. Use the monitoring from v0.17.0 and the Helm deployment from v0.18.0.
Compare results and recommend CPU and memory budgets for each environment.

Повторить один сценарий k6 для JAR без Docker, контейнера Docker и Kubernetes
в Minikube. Сверить SHA-256 JAR, лимиты ресурсов и тестовые данные. В каждом
окружении запускать один экземпляр. Использовать мониторинг из v0.17.0 и Helm
из v0.18.0. Сравнить результаты и подобрать CPU и память для каждой среды.

**Acceptance (#81).** Record a reproducible workload, throughput, latency, errors and recovery
time during simulated Meta and Auth0 outages. Verify monitoring detects failures
and recovery never replays writes, including those with unknown outcomes.

**Критерии готовности (#81).** Зафиксировать воспроизводимую нагрузку, пропускную способность, задержки,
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

The [ADR register](development/adr/README.md) records the review against v0.15.0.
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
