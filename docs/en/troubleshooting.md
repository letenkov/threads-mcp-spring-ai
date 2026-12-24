# Troubleshooting

[Documentation](../README.md) · [Русский](../ru/troubleshooting.md) · v0.4.0

## Local plugin for v0.4.0

| Symptom | Check |
|---|---|
| Enabled but no tools | Open a fresh local session. Check Java 21, the selected plugin and [private file permissions](plugin-installation.md#prepare-one-file). If two sessions started together, let the first finish import before restarting the second. |
| Settings still contain a token | [Check the import](plugin-installation.md#confirm-the-import). If any store or lock file exists, stop all sessions. Never delete locks or retry import over existing state. |
| Profile works but renewal is uncertain | Check the generation, expiry and phase locally. Renewal needs a running process. See [shared storage recovery](shared-stdio.md#diagnose-and-recover). |

## Before a tool call

| Symptom | Check |
|---|---|
| Server missing or exits immediately | Run `java -version` in the client's environment. Verify Java 21, the absolute path and the [JAR digest](installation.md). Check stderr locally |
| No prompt after starting Java | STDIO waits for a client. Stop with Ctrl+C and run [Inspector](getting-started.md) |
| Launcher rejects .env | Check the [file format](configuration.md), owner, permissions 0600 and token source. Manual mode requires a token. Managed mode can reopen an initialized store. Do not print the file |
| Six tools instead of eight | Confirm the active running process, flag source and client refresh. Six is the safe default |
| Eight tools unexpectedly | Disable writing in the active environment, stop all old processes, restart and verify six tools |
| Inspector exits 5 | Read the tool error below. A rejected call can still mean the connection succeeded |

## Tool errors

First check `isError`. If true, read `structuredContent.code` when available. Schema rejection can return only text in `content` containing `INVALID_ARGUMENT`. For example, a fractional limit fails the schema while zero reaches range validation. Do not rely on exact SDK wording.

| Code | Action |
|---|---|
| `INVALID_ARGUMENT` | Check types, required keys, target and page size. Remove unknown fields. Meta can also reject validly shaped input. |
| `NOT_AUTHORIZED` | Verify the token source, expiry and restart. This is expected in the no-token quick start. |
| `PERMISSION_DENIED` | Compare the expected ID with the intended profile. Check tester status and actual token grants. |
| `NOT_FOUND` | Confirm the ID is current and visible to the account. Use the ID, not a permalink. |
| `RATE_LIMITED` | Pause. Use `retryAfterSeconds` if present. Reassess the quota before another read. |
| `UPSTREAM_TIMEOUT` | Check connectivity and configured per-request timeouts. Review the account first if a write was attempted. |
| `UPSTREAM_ERROR` | Check availability. Unexpected IDs or duplicate requested metrics can also cause this error. |
| `WRITE_DISABLED` | The service blocked a write. In read-only mode the tools normally do not appear at all. |
| `CONTAINER_NOT_READY` | Readiness was checked once. Publication was not submitted. |
| `CONTAINER_FAILED` | The container failed or expired. No publication request was sent. |
| `PUBLISH_OUTCOME_UNKNOWN` | Stop. Inspect your posts or the conversation manually. A replay could create a duplicate. |

> [!WARNING]
> Never retry a write automatically. For a lost connection or uncertain publication use the [recovery steps](publishing.md). Even if a read is marked retryable, check the cause and any delay first.

For a [bug report](https://github.com/letenkov/threads-mcp-spring-ai/issues) include OS, Java version, client, server version, tool name and a minimal synthetic example. Remove secrets, environment dumps, account identifiers, personal data and raw responses. Never post credentials or sensitive security details in a public issue.

For a potential vulnerability, follow the [security policy](../../SECURITY.md).

## Managed tokens in v0.4.0

| Symptom | Action |
|---|---|
| Startup fails | Check the numeric owner ID, absolute path and permissions (0700 directory, 0600 file). Stop competing clients. Never bypass a lock or edit the JSON. |
| A new environment token is ignored | The existing store takes priority. For error 190, follow [recovery](configuration.md#recovery-and-rollback) with a new path. |
| Renewal does not run | Check both flags, issue and expiry times and process uptime. An expired token needs reauthorization. |
| Codex discovery succeeds but calls fail | Reuse one MCP session. A second process cannot open the same file. See [client checks](../development/v0.4.0-review.md#client-checks). |
