# Install Threads MCP v0.1.0

[Home](../../README.md) · [Русский](../ru/installation.md) · [Quick start](getting-started.md)

## Choose a setup

| Goal | Requirements |
|---|---|
| Connect an existing STDIO client | Java 21 and the release JAR |
| Check tools without an AI client | Add Node.js with npx for MCP Inspector |
| Use a private project .env | Add Python 3 and the project files on macOS/Linux |
| [Build or modify the server](../development/building.md) | Source checkout, JDK 21, Maven Wrapper and Python 3 for smoke tests |

## Install Java

Install [Temurin JDK 21](https://adoptium.net/temurin/releases/?version=21) for your OS and CPU.
Open a new terminal and run `java -version`. Look for version 21. If a GUI client
uses another Java, set its command to the absolute path of the Java 21 executable.

## Download and verify

Save both files from the same release in one dedicated folder. Keep their original names.

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.1.0/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.1.0/threads-mcp-spring-ai.jar.sha256)

Open a terminal in that folder. Run the command for your platform.

**macOS**

```bash
shasum -a 256 -c threads-mcp-spring-ai.jar.sha256
```

**Linux**

```bash
sha256sum -c threads-mcp-spring-ai.jar.sha256
```

Expect `threads-mcp-spring-ai.jar: OK`. On Windows, compare the result of
`Get-FileHash .\threads-mcp-spring-ai.jar -Algorithm SHA256` in PowerShell with
the hash in the checksum file, ignoring letter case. Windows has not been tested.

> [!IMPORTANT]
> If verification fails, stop. Check that the names and versions match and download both files again from [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.1.0).

## Connect a client

Continue to [MCP Inspector](getting-started.md), or copy the [JSON](../../examples/mcp-client.example.json)
or [Codex TOML](../../examples/codex.example.toml) settings into your client.
Replace the entire JAR path, including the example `target/` directory, with your file's
absolute path. Keep the arguments separate. The client starts Java and talks to it over
standard input and output. There is no URL or listening port.

## Use a private .env file

This optional macOS/Linux setup needs the [v0.1.0 source files](https://github.com/letenkov/threads-mcp-spring-ai/archive/refs/tags/v0.1.0.zip).
Extract them, create `target/` at the project root and place the verified JAR there.
In that root create a private `.env` from [.env.example](../../.env.example) only if it does not exist.

```bash
if [ ! -e .env ] && [ ! -L .env ]; then
  (umask 077 && cp -n .env.example .env)
fi
[ -f .env ] && [ ! -L .env ] && chmod 600 .env
```

Use a regular file owned by you, never a symlink. Enter a Threads user token in a
local editor and leave writing disabled. The [launcher](../../scripts/run_local.py)
requires a nonempty token. Select the [POSIX client settings](../../examples/codex-posix.example.toml)
and restart. For a credential-free test, use the direct JAR instead.

## Server settings

| Variable | Meaning |
|---|---|
| `THREADS_ACCESS_TOKEN` | User token for live calls. Required by the optional launcher |
| `THREADS_USER_ID` | Optional expected profile ID, 1–32 digits |
| `THREADS_API_VERSION` | Only `v1.0` |
| `THREADS_WRITE_ENABLED` | Defaults to `false`. Read [the safeguards](../../README.md#publishing-and-limits) before enabling writes |
| `THREADS_CONNECT_TIMEOUT` | Connect timeout per request, default `5s` |
| `THREADS_READ_TIMEOUT` | Read timeout per request, default `30s` |

Use a positive integer followed by `ms`, `s` or `m` for launcher timeouts, from 1 ms to 5 minutes. Restart the server after changes.
