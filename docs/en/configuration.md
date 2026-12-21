# Configure the server

[Documentation](../README.md) · [Русский](../ru/configuration.md) · v0.1.0

## Choose one source

| How you start the server | Where settings come from |
|---|---|
| Direct JAR | Environment of the Java process. A terminal export may be absent from a desktop client. No automatic .env loading |
| Python launcher | Only the project's private .env for Threads settings. Values exported in the terminal do not override the file |
| Quick start or smoke script | Credentials deliberately disabled. Use a normal [client configuration](clients.md) for live reads |

For direct startup, use your client's secure environment mechanism. Never include a token in CLI arguments, tool input, client configuration files, screenshots or logs. Use the raw token without a Bearer prefix.

## Server settings

| Variable | Meaning |
|---|---|
| `THREADS_ACCESS_TOKEN` | User token for live calls. Required by the optional launcher |
| `THREADS_USER_ID` | Optional expected profile ID, 1–32 digits |
| `THREADS_API_VERSION` | Only `v1.0` |
| `THREADS_WRITE_ENABLED` | Defaults to `false`. Read [the safeguards](publishing.md) before enabling writes |
| `THREADS_CONNECT_TIMEOUT` | Connect timeout per request, default `5s` |
| `THREADS_READ_TIMEOUT` | Read timeout per request, default `30s` |

Use a positive integer followed by `ms`, `s` or `m` for launcher timeouts, from 1 ms to 5 minutes. Restart the server after changes.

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

Use one `KEY=VALUE` per line with no spaces around the equals sign. Simple matching quotes and whole-line comments are allowed. Never add `export`, duplicate keys, inline comments, app secrets or variable substitutions. Start from the template with writing off.

## Rotate or revoke

Check the token expiry in Meta. The server never refreshes it. If a token leaks, revoke access in Threads, replace the token privately and stop old clients. For a routine replacement update the same source, restart and [verify the profile](mcp-inspector.md) before reading posts. If an ID check fails, keep the ID check enabled and verify the account.
