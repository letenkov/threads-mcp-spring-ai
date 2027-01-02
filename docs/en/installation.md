# Install Threads MCP

[Documentation](../README.md) · [Русский](../ru/installation.md) · v0.16.0

[Quick start](getting-started.md)

[Install on Windows, macOS and Linux · JAR and the Threads MCP plugin](plugin-installation.md)

## Choose a setup

| Goal | Requirements |
|---|---|
| [Install the plugin ZIP](plugin-installation.md#2-first-launch-of-the-private-zip) | Java 21, Codex CLI, unzip and local POSIX storage. Tested on macOS. Linux installation pending. No native Windows support |
| Connect an existing STDIO client | Java 21 and the release JAR |
| Check tools without an AI client | Add Node.js with npx for MCP Inspector |
| Use a private project .env | Add Python 3 and the project files on macOS/Linux |
| [Build or modify the server](../development/building.md) | Source checkout, JDK 21, Maven Wrapper and Python 3 for smoke tests |

## Install Java

**Install Java 21 LTS.** The packaged JAR and ZIP require only
[Eclipse Temurin JRE 21](https://adoptium.net/temurin/releases/?version=21&package=jre).
For source builds choose [JDK 21](https://adoptium.net/temurin/releases/?version=21&package=jdk).
If JDK 21 is already installed, skip the separate JRE. Java is not bundled.

Choose your OS and CPU (aarch64 for Apple Silicon, x64 for 64-bit Intel or AMD).
Add the Java 21 `bin` directory to PATH and fully restart the client.
In a new terminal run `java -version`. Look for `21` or `21.0.x` on the first line.
Check the executable with `where.exe java` on Windows or `command -v java` on
macOS and Linux. If the client cannot find Java, check its PATH. For direct JAR
setup you can specify the absolute path to the Java 21 executable.

## Download and verify

Save both files from the same release in one dedicated folder. Keep their original names.

- [threads-mcp-spring-ai.jar](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.16.0/threads-mcp-spring-ai.jar)
- [threads-mcp-spring-ai.jar.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.16.0/threads-mcp-spring-ai.jar.sha256)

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
> If verification fails, stop. Check that the names and versions match and download both files again from [GitHub Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.16.0).

## Connect a client

For [local profiles](configuration.md#named-local-profiles), use Java 21 and private POSIX storage.
With the downloaded JAR, replace `target/threads-mcp-spring-ai.jar` in the examples with its actual path.
For a named account, replace the Spring argument below with two arguments, `--profile` and the profile name.
Omit all arguments after the JAR path for `default`. Keep the Spring argument for environment-based startup.

Continue to [MCP Inspector](mcp-inspector.md), or copy the [JSON](../../examples/mcp-client.example.json)
or [Codex TOML](../../examples/codex.example.toml) settings into your client.
Replace the entire JAR path, including the example `target/` directory, with your file's
absolute path. Keep the arguments separate. The client starts Java and talks to it over
standard input and output. There is no URL or listening port.

## Use a private .env file

Follow the [launcher setup](configuration.md#use-a-private-env-file) for macOS/Linux. See [server settings](configuration.md#server-settings) for all six variables.
