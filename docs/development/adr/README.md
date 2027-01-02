# Реестр архитектурных решений

[Архитектура](../architecture.md) · [Проверка перед релизом](../testing.md#release-documentation-gate) · [Дорожная карта](../../ROADMAP.md)

Сверено 2 января 2027 года для v0.17.1. В таблице приведены действующие
границы решений. В исходных документах сохранены предложения и ограничения
на момент обсуждения. Полностью отменённых решений нет.

Для v0.19.0 проверили [чарт](../../../deploy/helm/threads-mcp/README.md) по ADR 017. [Сравнение с Kustomize](../../../deploy/helm/check.py) и [испытания в Minikube](../v0.19.0-plan.md) подтверждают прежние сетевые ограничения и одну реплику.

Для v0.18.0 сверили [ADR 017](017-kubernetes-deployment.md) с [манифестом](../../../deploy/kubernetes/deployment.yaml) и [результатами проверки в Minikube](../v0.18.0-plan.md).

В v0.15.0 [проверены границы сессий и журналирования](../v0.15.0-review.md). Изменений архитектуры нет.

В v0.14.0 [чтение своих ответов](../v0.14.0-review.md#client-checks) использует
токен пользователя и доступно только локально. Каталог HTTP по ADR 008 не изменился.

## Действующие решения

| ADR | Статус | Что действует сейчас | Код и проверки |
|---|---|---|---|
| [001 · Минимальный сервер](001-minimal-stdio-server.md) | Действует | Один аккаунт на процесс. STDIO остаётся транспортом по умолчанию. ADR 002 расширяет выбор источника токена, ADR 008 добавляет HTTP. | [ToolConfiguration](../../../src/main/java/ru/letenkov/threadsmcp/mcp/ToolConfiguration.java) · [Отчёт v0.2.0](../v0.2.0-review.md) |
| [002 · Токен Threads](002-threads-token-lifecycle.md) | Действует для v1 | В режиме v1 один процесс управляет файлом. Для общего хранилища v2 эту часть заменяет ADR 003. | [TokenLifecycleService](../../../src/main/java/ru/letenkov/threadsmcp/token/TokenLifecycleService.java) · [Отчёт v0.3.0](../v0.3.0-review.md) |
| [003 · Передача роли Writer](003-token-writer-handoff.md) | Реализовано | В общем хранилище STDIO v2 только владелец блокировки продлевает токен. После его выхода роль может перейти другому процессу. | [RenewalCoordinator](../../../src/main/java/ru/letenkov/threadsmcp/token/RenewalCoordinator.java) · [Отчёт v0.4.0](../v0.4.0-review.md) |
| [004 · Подтверждение записи](004-desktop-publishing.md) | Реализовано | Desktop отдельно разрешает посты и ответы. Перед отправкой пользователь подтверждает содержимое. HTTP остаётся доступным только для чтения. | [DesktopPublishing](../../../src/main/java/ru/letenkov/threadsmcp/service/DesktopPublishing.java) · [Отчёт v0.5.0](../v0.5.0-review.md) |
| [005 · Доступ к файлу](005-desktop-media-access.md) | Реализовано частично | Сохранены ограничения папки и согласие на чтение. Вместо отдельного эксперимента с размерами файла используется предпросмотр из ADR 006. | [LocalImage](../../../src/main/java/ru/letenkov/threadsmcp/service/LocalImage.java) · [Отчёт v0.6.0](../v0.6.0-review.md) |
| [006 · Публикация изображения](006-desktop-image-publishing.md) | Эксперимент | Доступны имитация и отправка через Facebook Page с отдельным подтверждением. Проверка доступности через 24–48 часов остаётся открытой. | [ImagePublication](../../../src/main/java/ru/letenkov/threadsmcp/client/ImagePublication.java) · [Отчёт v0.6.0](../v0.6.0-review.md) |
| [007 · Качество Java](007-code-quality.md) | Действует | В сборке применяются Spotless и Checkstyle. Архитектурные ограничения проверяются с помощью ArchUnit. | [pom.xml](../../../pom.xml) · [ArchitectureTest](../../../src/test/java/ru/letenkov/threadsmcp/ArchitectureTest.java) · [Отчёт v0.8.2](../v0.8.2-review.md) |
| [008 · Streamable HTTP](008-http-deployment.md) | Проверено на стенде | Проверены публичный HTTPS, Auth0 и чтение в ChatGPT для одного владельца. Готовность к промышленной эксплуатации оценивается отдельно. | [HttpSecurityConfiguration](../../../src/main/java/ru/letenkov/threadsmcp/config/HttpSecurityConfiguration.java) · [Отчёт v0.9.0](../v0.9.0-review.md) |
| [009 · Квоты и повторы](009-meta-quota.md) | Реализовано | Ограничение отправок и пауза действуют в пределах процесса. | [MetaQuota](../../../src/main/java/ru/letenkov/threadsmcp/client/MetaQuota.java) · [Отчёт v0.10.0](../v0.10.0-review.md) |
| [010 · Защита от циклов](010-agent-loop-protection.md) | Реализовано | У одного владельца история повторных ошибок сохраняется при смене HTTP-сессии в одном процессе. | [ReadLoopGuard](../../../src/main/java/ru/letenkov/threadsmcp/mcp/ReadLoopGuard.java) · [Отчёт v0.11.0](../v0.11.0-review.md) |
| [011 · HTTP-образ в GHCR](011-ghcr-image.md) | Реализовано | Для воспроизводимого развёртывания фиксируем digest индекса двух платформ. | [http_image.py](../../../scripts/http_image.py) · [CI](../../../.github/workflows/ci.yml) · [Отчёт v0.11.0](../v0.11.0-review.md) |
| [012 · Защита чтений Threads](012-api-resilience.md) | Реализовано | Общий срок чтения, лимиты параллелизма и повторов, пауза инструмента и опциональное объединение чтений. | [Замеры](../api-resilience-load.md) · [План](../api-resilience-plan.md) · [Отчёт v0.12.0](../v0.12.0-review.md) |
| [013 · Популярные темы](013-trending-data.md) | Принято 30.12.2026 | Явное включение для локального STDIO и Desktop. В HTTP инструмент отключён. | [Ограничения Meta и сценарии](../../research/trending-topics.md) |
| [014 · Токен приложения](014-app-access-token.md) | Выбор токена принят 30.12.2026 | Для списка тем выбран отдельный App Access Token без переключения на токен пользователя. Файл загружается только при локальном включении. | [План и проверки](../app-token-plan.md) |
| [015 · Управление локальными профилями](015-local-profile-management.md) | Accepted · 31.12.2026 | Java CLI управляет файлами профиля. Оба способа запуска используют блокировку на имя. В v0.16.0 запуск без аргументов выбирает `default`. [Проверки](../v0.16.0-review.md). | [План и критерии проверки](../java-profile-cli.md) |
| [016 · Метрики HTTP](016-http-metrics.md) | Accepted · 02.01.2027 | Экспорт по явному включению, отдельный ключ и закрытый набор меток. Экспорт #219, расширение HELP и метрик JVM. | [План](../v0.17.0-plan.md) · [Проверки](../v0.17.0-review.md) |
| [017 · Kubernetes Deployment](017-kubernetes-deployment.md) | Accepted · 02.01.2027 | Один Pod с TLS-прокси, локальные пробы и защищённый сбор метрик. | [План v0.18.0](../v0.18.0-plan.md) |

[План передачи роли Writer](003-token-writer-handoff-plan.md) относится к ADR 003.
При изменении решения укажите, какие режимы затронуты, дайте ссылки на
реализацию и проверку. Если решение заменено, свяжите обе записи и сохраните
исходное обоснование.
