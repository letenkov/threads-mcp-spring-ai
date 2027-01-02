# Security policy

Before enabling images, review [Desktop image permissions and recovery](docs/en/images.md). A preview shares the image with Desktop. Live publishing creates a temporary Facebook copy that may remain accessible if cleanup fails. Never include a CDN URL or the local journal in a public issue.

## Reporting a potential vulnerability

Keep technical details private. Do not put an exploit, token, personal information,
private URL, request dump or account data in a public issue or pull request.

Sign in to GitHub and [report a vulnerability privately](https://github.com/letenkov/threads-mcp-spring-ai/security/advisories/new).
You can also open the repository's [Security page](https://github.com/letenkov/threads-mcp-spring-ai/security)
and select **Report a vulnerability**.

In the private report, include the affected version, platform, impact and minimal
steps using synthetic data. Never include a real credential. For ordinary bugs
and documentation changes, see [Contributing](CONTRIBUTING.md).

## If a token may have leaked

1. Stop the affected client and server. Revoke the exposed access in Threads.
2. Remove it from local files, logs and shared material where possible. Deleting a copy does not revoke the credential.
3. Review the account for unexpected posts or replies. Replace the token in the [private configuration](docs/en/configuration.md).
4. Restart with writing disabled and verify the profile before restoring access.

## Scope

Release v0.19.0 defaults to local STDIO for one account. For the optional
[HTTP profile](docs/en/streamable-http.md), report authentication, session isolation
or proxy issues privately. Revoke affected OAuth credentials at their issuer.
Security-sensitive changes include token handling, logging, unintended writes, target validation
and unexpected outbound requests. Identify the exact release or commit in a report.
See [published versions](https://github.com/letenkov/threads-mcp-spring-ai/releases)
and [publishing safeguards](docs/en/publishing.md).

## Как сообщить о проблеме

Для [HTTP-профиля](docs/ru/streamable-http.md) сообщайте о проблемах авторизации,
изоляции сессий и прокси приватно. При утечке токена OAuth отзовите его у издателя.
Доступ к Threads отзывается отдельно.

Войдите в GitHub и [отправьте приватный отчёт](https://github.com/letenkov/threads-mcp-spring-ai/security/advisories/new).
Форму также можно открыть на [странице безопасности](https://github.com/letenkov/threads-mcp-spring-ai/security)
кнопкой **Report a vulnerability**.

Укажите версию или коммит, платформу, последствия и минимальные шаги на
синтетических данных. Не публикуйте детали уязвимости в Issues или PR.
Не передавайте реальные токены даже в приватном отчёте.

При утечке остановите клиент и сервер, отзовите доступ в Threads и проверьте
аккаунт. Замените токен в [приватной конфигурации](docs/ru/configuration.md),
запустите сервер с выключенной записью и сверьте профиль.

## Managed tokens in v0.19.0

Use one private local directory (0700) outside Git and build outputs for each
account. Use absolute paths without symlinks. The token and lock files require
0600. The store is **unencrypted**. Exclude it from sync and shared backups.
The exclusive v1 store allows one process. With [shared STDIO](docs/en/shared-stdio.md),
several processes can read a v2 store and one handles renewal. Avoid HTTP tracing and URL logging because
exchange and renewal requests contain credentials in query parameters.
If the app secret leaks, replace it in the app settings. After revoking a token,
[initialize a new store](docs/en/configuration.md#recovery-and-rollback).

## Защита токена в v0.19.0

Для каждого аккаунта используйте отдельный локальный каталог (0700) вне Git и
каталогов сборки. Нужен абсолютный путь без символических ссылок. Файл токена
и файл блокировки требуют прав 0600. Данные **не шифруются**. Исключите каталог
из синхронизации и общих резервных копий. Хранилище v1 рассчитано на один процесс.
В [общем режиме STDIO](docs/ru/shared-stdio.md) несколько процессов читают
хранилище v2, а один из них продлевает токен.
Отключите трассировку HTTP и запись URL в журналы. Параметры запросов при обмене
и продлении содержат секреты. При утечке секрета приложения замените его в
настройках приложения. После отзыва токена [создайте новое хранилище](docs/ru/configuration.md#восстановление-и-возврат-к-ручному-режиму).

## Experimental Trending Topics

Keep [local trends](docs/en/configuration.md#trending-topics) disabled unless your business
application can enforce [Meta’s data restrictions](docs/development/adr/013-trending-data.md).
STDIO does not prevent the client from forwarding tool results to a remote model.
The flag records an operator choice. It cannot verify eligibility or restrict downstream reuse.

Store the App Access Token separately from user credentials. Never include it in a plugin,
profile JSON, MCP request or log. The server reads a startup snapshot. To revoke access,
disable trends and stop all affected processes, then revoke the credential at the issuer.
Removing the file alone leaves a running process with its snapshot. HTTP cannot opt in.


## HTTP event streams · Потоки событий HTTP

The SSE event ID can contain the MCP session ID. Keep raw streams, authorization
headers and request bodies out of logs. [Verification scope](docs/development/v0.19.0-review.md).

ID события SSE может содержать идентификатор сессии MCP. Не записывайте в журналы
сырые потоки событий, заголовки авторизации и тела запросов.


## HTTP metrics · Метрики HTTP

Keep `/internal/metrics` off the public proxy. Use a separate private collector key.
The MCP JWT cannot read metrics. Rotate the key on both sides and restart the server.
[Collector setup](docs/en/streamable-http.md#optional-prometheus-export).

Не публикуйте `/internal/metrics` через внешний прокси. Для сборщика нужен отдельный
ключ. JWT клиента MCP не даёт доступа к метрикам. При смене ключа обновите обе
копии и перезапустите сервер. [Настройка](docs/ru/streamable-http.md#экспорт-prometheus).
