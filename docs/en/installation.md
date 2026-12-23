# Install Threads MCP

[Documentation](../README.md) · [Русский](../ru/installation.md) · v0.3.0

[Quick start](getting-started.md)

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

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.3.0/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.3.0/threads-mcp-spring-ai.jar.sha256)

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
> If verification fails, stop. Check that the names and versions match and download both files again from [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.3.0).

## Connect a client

Continue to [MCP Inspector](mcp-inspector.md), or copy the [JSON](../../examples/mcp-client.example.json)
or [Codex TOML](../../examples/codex.example.toml) settings into your client.
Replace the entire JAR path, including the example `target/` directory, with your file's
absolute path. Keep the arguments separate. The client starts Java and talks to it over
standard input and output. There is no URL or listening port.

## Use a private .env file

Follow the [launcher setup](configuration.md#use-a-private-env-file) for macOS/Linux. See [server settings](configuration.md#server-settings) for all six variables.
