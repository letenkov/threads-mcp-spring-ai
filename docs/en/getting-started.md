# First call without an AI client

[Documentation](../README.md) · [Русский](../ru/getting-started.md) · v0.13.0

[Installation](installation.md)

Use MCP Inspector to check the local connection. You can complete this page without a
Threads account, Codex or ChatGPT. No data will be read from or posted to Threads.

## 1. Prepare the terminal

[Verify the JAR](installation.md). Install [Node.js with npx](https://nodejs.org/en/download)
for Inspector. Run `node -v` and `npx --version`. Tested with Node.js 26.15.1 and Inspector 2.20.0.
The first npx invocation may download Inspector from npm.

Use a macOS or Linux shell in the JAR directory without secrets in the environment.
These commands force an empty token and disable writes. Each starts its own server process.

## 2. List the tools

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/list
```

Look for eight tools, including `threads_get_profile`. Compare the names with the
[tool list](../../README.md#what-can-i-do). Startup logs on stderr are expected.

## 3. Check a profile call

Run this separately from any build script.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/call --tool-name threads_get_profile
```

**Expected result** — `isError: true`, `NOT_AUTHORIZED` and Inspector exit code 5.
The server received the call and declined it because the token was deliberately empty.
This verifies the local connection. It does not check your Meta permissions.

## 4. Read your own profile

Switch to a [Inspector with a private token](mcp-inspector.md) or [a configured client](clients.md).
The test commands above always clear the token. Never paste a token into a command.
Call `threads_get_profile` with `{}`. Verify the returned `id` and `username` before reading posts.

## Troubleshooting

| Symptom | Next step |
|---|---|
| Unable to access jarfile | Run `pwd` and confirm that the verified JAR is in this folder |
| Java waits with no prompt | A direct STDIO process waits for a client. Stop it with Ctrl+C and run step 2 |
| npx is unavailable | Check Node.js and npm installation or use the [direct client config](installation.md#connect-a-client) |
| The real profile still returns NOT_AUTHORIZED | Check expiry and the server process environment. A direct JAR ignores .env |

[More diagnostics](troubleshooting.md) · [Documentation](../README.md)
