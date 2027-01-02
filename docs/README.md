# Threads MCP documentation · Документация

[English overview](../README.md) · [Обзор на русском](../README.ru.md)

[Documentation website](https://letenkov.github.io/threads-mcp-spring-ai/en/) · [Сайт документации](https://letenkov.github.io/threads-mcp-spring-ai/ru/)

[Privacy policy](../PRIVACY.md) · [Политика конфиденциальности](../PRIVACY.ru.md)

[v0.19.0 · Release notes · Описание релиза](releases/v0.19.0.md) ·
[Local plugin](en/plugin-installation.md) · [Локальный плагин](ru/plugin-installation.md)

[Desktop publishing](en/publishing.md) · [Публикация в Desktop](ru/publishing.md) ·
[Verification report · Отчёт о проверках](development/v0.19.0-review.md)

## Start here · Начало работы

| English | Русский |
|---|---|
| [Desktop images](en/images.md) | [Изображения в Desktop](ru/images.md) |
| [30 example prompts for ChatGPT Desktop](en/examples.md) | [30 примеров запросов для ChatGPT Desktop](ru/examples.md) |
| [Install Java and verify the JAR](en/installation.md) | [Установить Java и проверить JAR](ru/installation.md) |
| [Try the server without an AI client](en/getting-started.md) | [Проверить сервер без AI-клиента](ru/getting-started.md) |
| [Get a Threads user token](en/meta-setup.md) | [Получить токен Threads](ru/meta-setup.md) |
| [Configure the server](en/configuration.md) | [Настроить сервер](ru/configuration.md) |
| [JAR and the Threads MCP plugin on Windows, macOS and Linux](en/plugin-installation.md) | [JAR и плагин Threads MCP на Windows, macOS и Linux](ru/plugin-installation.md) |
| [Share a token across local STDIO sessions](en/shared-stdio.md) | [Использовать общий токен в локальных сеансах STDIO](ru/shared-stdio.md) |
| [Run the GHCR image with Docker Compose](en/http-deployment.md#ghcr) | [Запустить образ из GHCR через Docker Compose](ru/http-deployment.md#ghcr) |
| [Test Streamable HTTP](en/streamable-http.md) | [Проверить Streamable HTTP](ru/streamable-http.md) |
| [Test ChatGPT through OpenAI Tunnel](en/openai-tunnel.md) | [Проверить ChatGPT через OpenAI Tunnel](ru/openai-tunnel.md) |
| [Use Inspector with your account](en/mcp-inspector.md) | [Проверить аккаунт через Inspector](ru/mcp-inspector.md) |
| [Connect Codex or a JSON client](en/clients.md) | [Подключить Codex или JSON-клиент](ru/clients.md) |
| [Explore eight tools and example responses](en/tools.md) | [Изучить восемь инструментов и примеры ответов](ru/tools.md) |
| [Publish or reply safely](en/publishing.md) | [Опубликовать пост или ответ](ru/publishing.md) |
| [Check limits and compatibility](en/limitations.md) | [Проверить ограничения и совместимость](ru/limitations.md) |
| [Diagnose errors](en/troubleshooting.md) | [Разобраться с ошибками](ru/troubleshooting.md) |
| [Frequently asked questions](en/faq.md) | [Частые вопросы](ru/faq.md) |

## Client examples · Примеры подключения

- [STDIO JSON](../examples/mcp-client.example.json) · [Codex TOML](../examples/codex.example.toml)
- [Codex with a private .env on macOS/Linux](../examples/codex-posix.example.toml) · [.env.example](../.env.example)

## Development · Разработка

- [v0.13.0 · Trending Topics Foundations · План и критерии приёмки](development/v0.13.0-plan.md)
- [ADR 014 · Токен приложения для трендов](development/adr/014-app-access-token.md) · [План и проверки](development/app-token-plan.md)
- [Исследование Meta API · тренды, поиск и собственные ответы](research/meta-api-access.md)
- [Собственные ответы · права, контракт и план проверки #169](research/outgoing-replies.md)
- [Популярные темы · проверка API и ограничений Meta](research/trending-topics.md) · [ADR 013 · Доступ MCP-клиентов](development/adr/013-trending-data.md)
- [Реестр архитектурных решений](development/adr/README.md) · [Квоты и повторы · ADR 009](development/adr/009-meta-quota.md) · [Публикация HTTP-образа · ADR 011](development/adr/011-ghcr-image.md)
- [R0 · Замеры чтения через MCP](development/api-resilience-baseline.md) · [R9 · Нагрузка](development/api-resilience-load.md) · [ADR 012](development/adr/012-api-resilience.md) · [План защиты чтений](development/api-resilience-plan.md) · [Исследование](research/api-resilience.md)
- [Engineering case studies · Инженерные разборы](cases/README.md)

- [ADR 015 · Управление локальными профилями · Accepted](development/adr/015-local-profile-management.md)
- [План v0.16.0 · Управление локальными профилями](development/java-profile-cli.md) · [Отчёт о проверках](development/v0.16.0-review.md)
- [ADR 016 · Метрики Streamable HTTP для Prometheus · Accepted](development/adr/016-http-metrics.md)
- [План v0.17.0 · Метрики Micrometer, Prometheus и Grafana](development/v0.17.0-plan.md)
- [Проверки мониторинга v0.17.0](development/v0.17.0-review.md)
- [План v0.18.0 · Kubernetes Deployment через kubectl](development/v0.18.0-plan.md) · [Minikube RU](ru/kubernetes.md) · [EN](en/kubernetes.md)
- [План v0.19.0 · Helm Chart и публикация в OCI](development/v0.19.0-plan.md)
- [План v0.20.0 · Нагрузочные испытания JAR, Docker и Kubernetes](development/v0.20.0-plan.md)
- [План v0.21.0 · Готовность к эксплуатации](development/v0.21.0-plan.md)
- [План v0.15.0 · Усиление безопасности](development/v0.15.0-plan.md)
- [План v0.11.0 · Защита от циклических вызовов](development/v0.11.0-plan.md) · [ADR 010](development/adr/010-agent-loop-protection.md) · [Проверки](development/v0.11.0-review.md)
- [План v0.10.0 · Защита квоты Meta API](development/v0.10.0-plan.md) · [Проверки](development/v0.10.0-review.md)

- [План v0.9.0 · Развёртывание](development/v0.9.0-plan.md) · [Проверки](development/v0.9.0-review.md) · [ADR 008](development/adr/008-http-deployment.md) · [Docker и Compose](../deploy/http/README.md)
- [Стиль Java](development/java-code-style.md) · [Границы ответственности и качество кода · ADR 007](development/adr/007-code-quality.md)
- [План v0.8.2 · Качество кода и рефакторинг](development/v0.8.2-plan.md) · [Результаты и проверки v0.8.2](development/v0.8.2-review.md)
- [План v0.8.1 · Инструменты и документация](development/v0.8.1-plan.md) · [Проверки v0.8.1](development/v0.8.1-review.md)
- [План v0.8.0 · Расширенная аналитика](development/v0.8.0-plan.md) · [Контракт MCP](development/advanced-analytics.md) · [Исследование Threads Insights](research/threads-insights.md) · [Проверки v0.8.0](development/v0.8.0-review.md)
- [План v0.7.0 · Поиск и упоминания](development/v0.7.0-plan.md) · [Контракт MCP](development/search-and-mentions.md) · [Проверки v0.7.0](development/v0.7.0-review.md)
- [План v0.6.2](development/v0.6.2-plan.md) · [Проверки v0.6.2](development/v0.6.2-review.md)
- [План v0.6.1](development/v0.6.1-plan.md) · [Security & Compliance](development/security-compliance.md) · [Проверки v0.6.1](development/v0.6.1-review.md)
- [Contributing](../CONTRIBUTING.md) · [Security policy](../SECURITY.md) · [MIT License](../LICENSE)
- [Build](development/building.md) · [Tests and CI](development/testing.md) · [Architecture](development/architecture.md) · [Threads API](development/threads-api.md)
- [Требования](development/requirements.md) · [Решение о локальном STDIO](development/adr/001-minimal-stdio-server.md)
- [Управление токеном · ADR 002](development/adr/002-threads-token-lifecycle.md) · [План и журнал v0.3.0](development/v0.3.0-plan.md)
- [Передача роли Writer между процессами STDIO · ADR 003](development/adr/003-token-writer-handoff.md) · [Исследование M7.0.3](research/chatgpt-desktop-multiprocess.md)
- [План реализации ADR 003 и критерии приёмки](development/adr/003-token-writer-handoff-plan.md) · [Проверка пакета Shared STDIO · T9](research/codex-desktop-shared-stdio.md)
- [Ввод секретов в ChatGPT Desktop · проверка настроек локального плагина](research/chatgpt-desktop-plugin-credentials.md)
- [План и журнал v0.4.0](development/v0.4.0-plan.md)
- [Подтверждение публикаций · ADR 004](development/adr/004-desktop-publishing.md) · [План v0.5.0 и приёмка P5](development/v0.5.0-plan.md) · [Проверки v0.5.0](development/v0.5.0-review.md) · [Исследование Elicitation](research/chatgpt-desktop-publishing.md)
- [Изображения v0.6.0 и эксперименты с видео · исследования Desktop](research/chatgpt-desktop-media-publishing.md) · [Вложения из чата](research/chatgpt-desktop-file-inputs.md)
- [Выбор изображения вне фиксированной папки](research/chatgpt-desktop-file-selection.md) · [Доступ к локальному изображению · ADR 005](development/adr/005-desktop-media-access.md)
- [Публикация изображений · ADR 006](development/adr/006-desktop-image-publishing.md) · [План v0.6.0 и критерии приёмки](development/v0.6.0-plan.md) · [Проверки v0.6.0](development/v0.6.0-review.md)
- [Local image preview](en/images.md) · [Локальный предпросмотр](ru/images.md) · [Отчёт и ручная проверка](development/image-simulation-review.md)
- [Проверка предпросмотра на встроенных изображениях](../examples/experiments/image-preview/README.md)
- [Roadmap · План развития](ROADMAP.md) · [План документации](DOCUMENTATION_REFACTORING_PLAN.md)

## Releases and history · Версии и история

[Release tracking · Учёт релизов](development/release-tracking.md) · [GitHub Project](https://github.com/users/letenkov/projects/13)

[Changelog](../CHANGELOG.md) · [Archive · Архив](archive/README.md)

| Version · Версия | Release notes · Описание релиза | Verification · Проверки |
|---|---|---|
| v0.19.0 | [Helm Chart](releases/v0.19.0.md) | [Verification report](development/v0.19.0-review.md) |
| v0.18.0 | [Kubernetes Deployment](releases/v0.18.0.md) | [Verification report](development/v0.18.0-review.md) |
| v0.17.1 | [Publishing Error Diagnostics](releases/v0.17.1.md) | [Verification report](development/v0.17.1-review.md) |
| v0.17.0 | [Observability & Monitoring](releases/v0.17.0.md) | [Verification report](development/v0.17.0-review.md) |
| v0.16.0 | [Local Profile Management](releases/v0.16.0.md) | [Verification report](development/v0.16.0-review.md) |
| v0.15.0 | [Security Hardening](releases/v0.15.0.md) | [Verification report](development/v0.15.0-review.md) |
| v0.14.0 | [Outgoing Replies](releases/v0.14.0.md) | [Verification report](development/v0.14.0-review.md) |
| v0.13.0 | [Trending Topics Foundations](releases/v0.13.0.md) | [Verification report](development/v0.13.0-review.md) |
| v0.12.0 | [Threads API read resilience](releases/v0.12.0.md) | [Verification report](development/v0.12.0-review.md) |
| v0.11.0 | [Agent Loop Protection](releases/v0.11.0.md) | [Verification report](development/v0.11.0-review.md) |
| v0.10.0 | [Meta API quota protection](releases/v0.10.0.md) | [Verification report](development/v0.10.0-review.md) |
| v0.9.0 | [Deployment](releases/v0.9.0.md) | [Verification report](development/v0.9.0-review.md) |
| v0.8.2 | [Code Quality & Refactoring](releases/v0.8.2.md) | [Verification report](development/v0.8.2-review.md) |
| v0.8.1 | [Tooling & Documentation](releases/v0.8.1.md) | [Verification report](development/v0.8.1-review.md) |
| v0.8.0 | [Advanced Analytics](releases/v0.8.0.md) | [Verification report](development/v0.8.0-review.md) |
| v0.7.0 | [Search & Mentions](releases/v0.7.0.md) | [Verification report](development/v0.7.0-review.md) |
| v0.6.2 | [Documentation Website](releases/v0.6.2.md) | [Verification report](development/v0.6.2-review.md) |
| v0.6.1 | [Security & Compliance](releases/v0.6.1.md) | [Verification report](development/v0.6.1-review.md) |
| v0.6.0 | [Desktop Image Publishing](releases/v0.6.0.md) | [Verification report](development/v0.6.0-review.md) |
| v0.5.0 | [Confirmed Desktop Publishing](releases/v0.5.0.md) | [Verification report](development/v0.5.0-review.md) |
| v0.4.0 | [Local Threads MCP plugin](releases/v0.4.0.md) | [Verification report](development/v0.4.0-review.md) |
| v0.3.0 | [Threads token management](releases/v0.3.0.md) | [Verification report](development/v0.3.0-review.md) |
| v0.2.0 | [Streamable HTTP](releases/v0.2.0.md) | [Verification report](development/v0.2.0-review.md) |
| v0.1.0 | [Local STDIO server](releases/v0.1.0.md) | [Verification history](archive/v0.1.0/build-status.md) |
