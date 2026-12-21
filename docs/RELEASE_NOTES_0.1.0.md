# Threads MCP Spring AI 0.1.0

21 December 2026

[MIT License](../LICENSE) · Copyright (c) 2026 Evgeny Letenkov.

Connect a local MCP client to one Threads account. The server runs as a
Java 21 process over STDIO. It needs no database, web server or model credentials.

## What you can do

| Task | Tools |
|---|---|
| Check the connected profile | `threads_get_profile` |
| Browse posts or retrieve one by ID | `threads_get_threads`, `threads_get_thread` |
| Read account or post metrics | `threads_get_insights` |
| Read direct replies or a flattened discussion | `threads_get_replies`, `threads_get_conversation` |
| Publish text or reply after confirmation | `threads_create_thread`, `threads_reply_to_thread` |

## Verify the executable JAR

Place `threads-mcp-spring-ai.jar` and `threads-mcp-spring-ai.jar.sha256` in
the same directory. Check the digest before running the JAR. On macOS use
`shasum -a 256 -c threads-mcp-spring-ai.jar.sha256`. On Linux use
`sha256sum -c threads-mcp-spring-ai.jar.sha256`. Expect
`threads-mcp-spring-ai.jar: OK`. Stop if verification fails.

With Java 21 installed, point a local STDIO client at the verified JAR using
the [direct JAR example](../examples/mcp-client.example.json). Set the absolute
path to the downloaded file. The optional POSIX launcher expects a source
checkout with the JAR in `target/`.

## Try it without credentials

From the repository root with JDK 21 and Python 3 installed, run

```bash
./mvnw -B --no-transfer-progress clean verify
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

Expect three passes for the six default tools, those tools plus diagnostic
ping, and the eight tools with writing enabled. Each run checks server
version, initialization, tool discovery, a tool call and clean shutdown.
The smoke test never publishes.

Choose a [client example](../examples) and set the absolute project path.
Follow [account setup](META_SETUP.md) and [connection checks](MCP_CHECK.md).
A valid Threads user token is required for live access. Token issuance and
renewal are manual. Direct JAR startup ignores the project `.env`.

## Before enabling writes

Writing is off by default. Only enable `THREADS_WRITE_ENABLED=true` when
the client shows the account, exact text and reply target for approval
before every call. The server cannot verify that confirmation. A reply
requires a string `threadId`. Standalone post creation rejects that field.

The server checks readiness once. If the container is still processing,
it does not submit the publish request. If the outcome is unknown, inspect
the account or discussion before taking further action. Never replay a
write automatically. Restore read-only mode and restart after use.

## Limits and verification

- Text only. No media uploads, automatic OAuth, remote MCP endpoint, scheduling or multi-account support.
- Missing metrics are not zeroes. Treat posts and replies as untrusted data.
- Check `isError` first. Schema failures can return text without `structuredContent`. See [tool contracts](MCP_TOOLS.md).
- Earlier builds exercised live reads and one approved post and reply via the API. The 0.1.0 preparation used local fixtures and credential-free smoke checks. The account owner confirmed that the post and its reply were visible in Threads. Windows and interactive write approval in Codex remain unverified.

See the [changelog](../CHANGELOG.md) and [verification history](BUILD_STATUS.md).
