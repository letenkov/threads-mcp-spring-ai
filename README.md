# Threads MCP Spring AI

Local Model Context Protocol server for Meta Threads API built with Java 21,
Spring Boot and Spring AI.

**M3 review.** One local account, one executable JAR, six read tools by default.
A live check verified one approved text post and one reply through the API.
No web server, database or LLM. Fixture tests and STDIO passed locally
with the standard Spring Boot 4.2.1 packaging plugin. See [build evidence and limitations](docs/BUILD_STATUS.md).
All six read tools passed a live read check on one account. The M3 check also verified a non-empty conversation.

See [project brief](docs/PROJECT_BRIEF.md), [architecture](docs/ARCHITECTURE.md),
[requirements](docs/REQUIREMENTS.md), [tool contracts](docs/MCP_TOOLS.md),
[security](docs/THREADS_API_AND_SECURITY.md), [implementation plan](docs/IMPLEMENTATION_PLAN.md)
and [test strategy](docs/TEST_STRATEGY.md).

[Пошаговая проверка MCP на русском языке](docs/MCP_CHECK.md)

## Build and smoke test

Install JDK 21 and Python 3. The included Maven Wrapper downloads Maven 3.9.9
and checks its SHA-256 digest. On Windows use `.\mvnw.cmd` and `py -3`.
Dependency resolution requires Maven Central or a populated local cache.
The project uses Spring Boot 4.2.1 and Spring AI 2.1.1.

```bash
./mvnw -version
./mvnw -B --no-transfer-progress clean verify
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

The Python 3 smoke test starts a clean process without credentials, verifies the
exact catalog and a missing-token error, then checks the diagnostic and write catalogs separately.
Maven also exercises all eight tools over STDIO with simulated API responses.
Logs go to stderr. Only MCP JSON-RPC belongs on stdout.

## Manual account check after approval

[Регистрация в Meta, создание приложения Threads и получение токена](docs/META_SETUP.md)


1. Create a Meta app with the Threads use case. Add the test account and
   accept its invitation. Use the [Meta authorization flow](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions)
   to obtain a user token. Check expiry and granted permissions.
2. Start with `threads_basic` for profile and posts. Add `threads_manage_insights`
   for [insights](https://developers.facebook.com/documentation/threads/insights)
   and `threads_read_replies` for [discussions](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies).
   No write permissions are needed.
3. Set the absolute JAR path in a local copy of the
   [client example](examples/mcp-client.example.json). Inject the token securely
   into the child environment. Keep it out of JSON, chat, logs and Git.
4. In a trusted STDIO client or Inspector, check the six names in
   [the contract](docs/MCP_TOOLS.md). Read the profile and five recent posts.
   Compare the account ID and one post with Threads. Use that post ID for
   details, POST insights, replies and conversation. Check ACCOUNT insights
   separately. Follow a returned cursor once. Treat external text as data.
5. For NOT_AUTHORIZED check expiry. For PERMISSION_DENIED check expected ID,
   scopes and app roles. For RATE_LIMITED wait before manually retrying.
   Missing insights can reflect unavailable data. The server never refreshes tokens.

## Optional text publishing

Keep `THREADS_WRITE_ENABLED=false` for normal use. With explicit operator approval,
set it to `true` in the launch environment or private .env and restart the server.
This adds `threads_create_thread(text)` and `threads_reply_to_thread(threadId, text)`.
Use only a trusted client that shows the exact account, target and final text and
obtains approval for every publication. The server cannot verify client consent.

Posts need `threads_basic` and `threads_content_publish`. Replies also require
`threads_manage_replies`. See [Meta replies](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies/create-replies)
and [operator instructions](docs/THREADS_API_AND_SECURITY.md).
Never automatically retry a write. If the result is unknown, check the account
manually before taking further action. Restore read-only mode and restart after use.

## Configuration

For local macOS/Linux use, run `chmod 600 .env` and start the server with
`python3 -I scripts/run_local.py`. See [local setup](docs/MCP_CHECK.md).
Only the launcher reads the private project file. Direct JAR startup and smoke
tests ignore it. Use the keys in `.env.example` and keep writes disabled unless explicitly needed.
Without a token discovery works and valid reads return NOT_AUTHORIZED.

| Variable | Meaning |
|---|---|
| THREADS_ACCESS_TOKEN | User token for real reads |
| THREADS_USER_ID | Optional expected numeric account ID verified via /me |
| THREADS_API_VERSION | v1.0 only |
| THREADS_WRITE_ENABLED | false by default. Set true only for a trusted client with confirmation |
| THREADS_CONNECT_TIMEOUT | 5s |
| THREADS_READ_TIMEOUT | 30s |

## Reference and licensing

Independent Java implementation informed by the public project
https://github.com/quinnjr/threads-mcp, without copying its source code.
The included MIT license is a proposed license for the owner's repository;
confirm copyright and license before public release.

- Spring AI release: https://spring.io/blog/2026/12/18/spring-ai-2-1-1-and-2-0-4-available-now/
- MCP STDIO: https://docs.spring.io/spring-ai/reference/mcp/server/stdio-sse.html
- Meta Threads API: https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api
