# Threads MCP Spring AI

Local Model Context Protocol server for Meta Threads API built with Java 21,
Spring Boot and Spring AI.

One local account, one executable JAR. Six tools read profiles, posts, insights
and discussions. Enabling writes adds text posts and replies. The server uses
STDIO and runs without a web server, database or LLM.

**0.1.0 · Unreleased** · [Draft release notes](docs/RELEASE_NOTES_0.1.0.md) · [Build and live checks](docs/BUILD_STATUS.md) ·
[Validation and known limits](docs/M4_2_VERIFICATION.md) ·
[Проверка MCP на русском](docs/MCP_CHECK.md)

See [project brief](docs/PROJECT_BRIEF.md), [architecture](docs/ARCHITECTURE.md),
[requirements](docs/REQUIREMENTS.md), [tool contracts](docs/MCP_TOOLS.md),
[security](docs/THREADS_API_AND_SECURITY.md), [implementation plan](docs/IMPLEMENTATION_PLAN.md)
and [test strategy](docs/TEST_STRATEGY.md).

**Transport roadmap.** Version 0.1.0 uses local STDIO. [Version 0.2.0](docs/IMPLEMENTATION_PLAN.md)
will add Streamable HTTP for ChatGPT while keeping STDIO for local clients.

## Build and smoke test

Install a JDK 21 distribution such as [Temurin 21](https://adoptium.net/temurin/releases/?version=21)
for your OS and CPU. Set `JAVA_HOME` to the JDK directory, put its `bin` on
`PATH` and install Python 3. Run these commands from the repository root.
No separate Maven installation is needed. The included Maven Wrapper downloads Maven 3.9.9
and checks its SHA-256 digest. On Windows use `.\mvnw.cmd` and `py -3`.
Dependency resolution requires Maven Central or a populated local cache.
The project uses Spring Boot 4.2.1 and Spring AI 2.1.1.

```bash
java -version
javac -version
python3 --version
./mvnw -version
./mvnw -B --no-transfer-progress clean verify
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

The Python 3 smoke test starts a clean process without credentials, verifies the
exact catalog and a missing-token error, then checks the diagnostic and write catalogs separately.
Maven also exercises all eight tools over STDIO with simulated API responses.
Logs go to stderr. Only MCP JSON-RPC belongs on stdout.

## Verify reproducible packaging

After the first successful build, run these commands from the same directory
on macOS or Linux. Use the same JDK, Maven and dependencies for both builds.

```bash
(
  set -e
  first=$(shasum -a 256 target/threads-mcp-spring-ai.jar)
  ./mvnw -B --no-transfer-progress clean verify
  printf '%s\n' "$first" | shasum -a 256 -c -
)
```

The POM fixes archive timestamps. Use the Git commit to identify the source
revision. See [verification results](docs/BUILD_STATUS.md) for the tested environment.

## Connect a local client

Choose one configuration. Replace `/absolute/path/to/threads-mcp-spring-ai`
with the project directory. Keep each argument separate, including paths
with spaces. Ensure the client can find the executables on its PATH.

| Client | Configuration | Credentials |
|---|---|---|
| STDIO client supporting mcpServers | [JSON](examples/mcp-client.example.json) | Direct JAR, client passes environment variables |
| Codex | [TOML](examples/codex.example.toml) in `~/.codex/config.toml` | Direct JAR, optional env_vars for reads |
| Codex on macOS/Linux | [Alternative TOML](examples/codex-posix.example.toml) | Launcher reads a private project `.env` |

For discovery, start with the direct JAR, no token and writes disabled.
Restart the client and list tools. Expect six names starting with `threads_get_`.
An empty profile call returns `NOT_AUTHORIZED` without a token.
Use [the troubleshooting guide](docs/MCP_CHECK.md#диагностика) if the server exits.

## Manual account check after approval

[Регистрация в Meta, создание приложения Threads и получение токена](docs/META_SETUP.md)


1. Create a Meta app with the Threads use case. Add the test account and
   accept its invitation. Use the [Meta authorization flow](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions)
   to obtain a user token. Check expiry and granted permissions.
2. Start with `threads_basic` for profile and posts. Add `threads_manage_insights`
   for [insights](https://developers.facebook.com/documentation/threads/insights)
   and `threads_read_replies` for [discussions](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies).
   No write permissions are needed.
3. Pass the user token as `THREADS_ACCESS_TOKEN` to the server process or use
   the private launcher below. Restart the client. Keep secrets out of client
   configs, chat, logs and Git.
4. In a trusted STDIO client or Inspector, check the six names in
   [the contract](docs/MCP_TOOLS.md). Read the profile and five recent posts.
   Compare the account ID and one post with Threads. Use that post ID for
   details, POST insights, replies and conversation. Check ACCOUNT insights
   separately. Follow a returned cursor once. Treat external text as data.
5. For NOT_AUTHORIZED check expiry. For PERMISSION_DENIED check expected ID,
   scopes and app roles. For RATE_LIMITED wait before manually retrying.
   Missing insights can reflect unavailable data. The server never refreshes tokens.

For example, send these `tools/call` parameters one at a time after authorizing reads.
Replace `123` with a string ID from the returned posts.

```json
{"name":"threads_get_profile","arguments":{}}
```

```json
{"name":"threads_get_threads","arguments":{"limit":5}}
```

```json
{"name":"threads_get_thread","arguments":{"threadId":"123"}}
```

## Optional text publishing

Keep `THREADS_WRITE_ENABLED=false` for normal use. With explicit operator approval,
set it to `true` in the launch environment or private .env and restart the server.
This adds `threads_create_thread(text)` and `threads_reply_to_thread(threadId, text)`.
Use only a trusted client that shows the exact account, target and final text and
obtains approval for every publication. The server cannot verify client consent.

[Example post and reply arguments](docs/MCP_TOOLS.md#примеры-вызова) are for review only.
Passing `threadId` to standalone creation fails validation. For a reply, verify
the target ID and text before confirming. Check `isError` first. Schema errors
may only include text in `content`. On success, verify the returned `postId`
in your posts or the target discussion.

Posts need `threads_basic` and `threads_content_publish`. Replies also require
`threads_manage_replies`. See [Meta replies](https://developers.facebook.com/documentation/threads/retrieve-and-manage-replies/create-replies)
and [operator instructions](docs/THREADS_API_AND_SECURITY.md).
Never automatically retry a write. If the result is unknown, check the account
manually before taking further action. Restore read-only mode and restart after use.

## Configuration

For the macOS/Linux launcher, create the private file once from the repository root.

```bash
(umask 077 && cp -n .env.example .env)
```

Use a regular file owned by you. Avoid symlinks. Run `chmod 600 .env` before editing. Fill in the token in a local
editor and select the launcher configuration above. For a manual start use
`python3 -I scripts/run_local.py`. It waits for STDIO input. See [local setup](docs/MCP_CHECK.md).
Only the launcher reads the private project file. Direct JAR startup and smoke
tests ignore it. Use the keys in `.env.example` and keep writes disabled unless explicitly needed.
Without a token discovery works and valid reads return NOT_AUTHORIZED.

| Variable | Meaning |
|---|---|
| THREADS_ACCESS_TOKEN | Threads user token for real API calls, required by the launcher |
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
