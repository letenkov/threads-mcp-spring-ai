# Troubleshooting

[Documentation](../README.md) · [Русский](../ru/troubleshooting.md) · v0.19.0

[CLI connection check](images.md#connection-check) · In v0.19.0 the owner checks both accounts from the terminal. For [incomplete operations](images.md#live-image-publishing), never repeat a post or deletion.

## Desktop publishing

These codes apply to the [v0.19.0 ZIP](publishing.md). Check the plugin
source first. If you see a duplicate name during import, [update the existing plugin](plugin-installation.md#update-through-plugin-creator).

| Result | What to do |
|---|---|
| `WRITE_DISABLED` or missing tool | Check both [private flags](plugin-installation.md#desktop-publishing-permissions), restart sessions and verify token permissions. Replies require posts. |
| `FORM_UNAVAILABLE` | Use a trusted interactive client with MCP form support. Stop if the client approves on its own. |
| `DECLINED`, `CANCELLED`, `NOT_CONFIRMED`, `CONFIRMATION_TIMEOUT` | Stop. Do not retry. The form expires after 90 seconds. |
| `TARGET_CHANGED`, `TARGET_UNAVAILABLE` | Read the discussion again and review the exact parent before a new decision. |
| `ALREADY_PUBLISHED` | Find the earlier post in Threads. Do not resubmit it. |
| [`PUBLISH_BUSY`](publishing.md#one-publication-at-a-time) | Wait for the active operation to finish and check Threads. Another session may hold the journal lock. Do not retry automatically. |
| `PUBLISH_STATE_UNAVAILABLE` | Stop. Preserve the journal and locks. Check ownership and private directory permissions. |
| `PUBLISH_OUTCOME_UNKNOWN` or lost response | Verify the account, text, time and target in Threads. A missing result on one page is inconclusive. |

For a confirmed uncertain operation, run the matching v0.19.0 JAR in a local
terminal with `java -jar threads-mcp-spring-ai.jar --reconcile-publication OPERATION_ID`.
Use the returned `operationId`, not the form number. Enter `FOUND <postId>`
with the actual ID if found, or `NOT_SENT` only if you know it was never sent.
Confirm with the full operation ID. Press Enter to cancel if unsure. The command
updates the journal locally. A wrong decision can allow a duplicate.

For API errors, record `stage`, `httpStatus`, `apiErrorCode` and `apiErrorSubcode` when present.
Keep tokens and raw responses private.

## Local plugin for v0.19.0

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
| Read-only catalog size | Expect nine local reads by default or ten with trends enabled. HTTP exposes eight. Check the [tool names](tools.md) and server version |
| Unexpected publishing tools | Disable writes in the active configuration, restart all server processes and check that the publishing tools are gone |
| Inspector exits 5 | Read the tool error below. A rejected call can still mean the connection succeeded |

## Tool errors

First check `isError`. If true, read `structuredContent.code` when available. Schema rejection can return only text in `content` containing `INVALID_ARGUMENT`. For example, a fractional limit fails the schema while zero reaches range validation. Do not rely on exact SDK wording.

| Code | Action |
|---|---|
| `TEXT_TOO_LONG` | Shorten the [text](publishing.md#text-limit) by at least `exceededBy` weighted units. Review the edit before sending. |
| `IMAGE_UNAVAILABLE` | See the [preview reason](images.md#preview-errors). No draft was created. |
| `INVALID_ARGUMENT` | Check types, required keys, target and page size. Remove unknown fields. Meta can also reject validly shaped input. |
| `NOT_AUTHORIZED` | Verify the token source, expiry and restart. This is expected in the no-token quick start. |
| `PERMISSION_DENIED` | Compare the expected ID with the intended profile. Check tester status and actual token grants. |
| `NOT_FOUND` | Confirm the ID is current and visible to the account. Use the ID, not a permalink. |
| `AGENT_LOOP_DETECTED` | Stop retrying. Check the original error and arguments before starting another read. |
| `RATE_LIMITED` | Pause. Use `retryAfterSeconds` if present. Reassess the quota before another read. |
| `UPSTREAM_TIMEOUT` | Check connectivity and [read timeouts](configuration.md). In v0.19.0, owner verification and both GET attempts share one time budget. Review the account first if a write was attempted. |
| `UPSTREAM_ERROR` | Check availability. Unexpected IDs or duplicate requested metrics can also cause this error. |
| `WRITE_DISABLED` | The service blocked a write. In read-only mode the tools normally do not appear at all. |
| `CONTAINER_NOT_READY` | Readiness was checked once. Publication was not submitted. |
| `CONTAINER_FAILED` | The container failed or expired. No publication request was sent. |
| `PUBLISH_OUTCOME_UNKNOWN` | Stop. Inspect your posts or the conversation manually. A replay could create a duplicate. |

In v0.19.0, the client receives a delay in seconds
even when Meta sends a date in `Retry-After`. A missing, expired or unusable
delay defaults to 60 seconds. For example, on `retryAfterSeconds: 90`,
stop the current attempt and wait at least 90 seconds before reading again.
All sessions on the same server process share the pause. The server also
limits Threads API requests to 60 per rolling minute. Owner checks and failed
requests count toward this local limit. Meta’s remaining quota is unknown.

Stop the current attempt and show the remaining delay. During the pause,
repeating a read returns `RATE_LIMITED` before the owner check. This saves API
requests, but repeated tool calls can still cost model tokens. Restarting the
process clears the local limits. Other processes track their own limits.

In v0.19.0, the server may repeat the main read request
once on HTTP 502, 503 or 504 without a Graph error or a `Retry-After` header.
The retry counts toward the quota and uses only the remaining read time.
HTTP 429 returns a cooldown immediately. If the read fails, show the error
to the user and stop.

For example, when the tool returns `RATE_LIMITED` with `retryAfterSeconds: 45`,
the agent can say “I stopped. You can try again in 45 seconds.”
The flag `retryable: true` alone does not instruct the agent to call again.
See the [example prompt](examples.md#3-recent-posts).

> [!WARNING]
> Never retry a write automatically. For a lost connection or uncertain publication use the [recovery steps](publishing.md). Even if a read is marked retryable, check the cause and any delay first.

For a [bug report](https://github.com/letenkov/threads-mcp-spring-ai/issues) include OS, Java version, client, server version, tool name and a minimal synthetic example. Remove secrets, environment dumps, account identifiers, personal data and raw responses. Never post credentials or sensitive security details in a public issue.

For a potential vulnerability, follow the [security policy](../../SECURITY.md).

## Repeated reads

The default read tools track identical calls within one server process.
By default, two consecutive `NOT_FOUND` or two consecutive `INVALID_ARGUMENT`
responses from the main Meta read within 30 seconds block that call for 60 seconds.
Local validation errors do not count. The first two errors are unchanged.
Further attempts return `AGENT_LOOP_DETECTED` with `retryable=false` before any
owner check. A shared `RATE_LIMITED` pause takes precedence. Repeating the call
does not extend the block and can still consume model tokens.

For example, omitting `limit` and passing `limit=25` identify the same page.
A successful read breaks the error streak. All HTTP clients of the configured owner share this
history. A block in one client affects identical reads in another, even after
reconnecting or renewing the JWT. Separate server processes, including
separate STDIO launches, have independent histories.

On the third identical call with the default settings, check `isError=true`
and read the following `structuredContent`.

```json
{
  "code": "AGENT_LOOP_DETECTED",
  "message": "Repeated read failure. Stop retrying this call and review its arguments.",
  "retryable": false,
  "retryAfterSeconds": null,
  "containerId": null
}
```

Stop the current attempt. A null delay gives no instruction to retry. Do not
poll, change arguments just to bypass the block, or start a new session.
For a missing post, tell the user “I stopped retrying. Please check the post
ID and whether the account can see it.”

See [threshold and timing settings](configuration.md#repeated-reads).

Each process tracks up to 1,024 keys. Incoming reads clear expired entries.
At capacity the server evicts the oldest idle failure streak. If every slot
is blocked or in use, new keys temporarily have no loop history. The shared
quota still applies. Restarting clears all history, blocks and counts.

With a Micrometer registry, `threads.loop.rejected` counts MCP reads rejected
with `AGENT_LOOP_DETECTED`. A single read can require several HTTP requests,
so this count cannot tell you exactly how many requests were avoided.

### Read metrics

If Spring can select a Micrometer registry, compare `threads.read.calls`
with `threads.read.dispatches` by tool. A post read with an owner check
and a retry counts as one call and three dispatches (owner, main, retry).
`threads.read.duration` times the operation and `threads.read.active` tracks
in-flight exchanges. A 429 from Meta counts as an error. A later local
refusal during the pause increments `threads.read.rejected` with reason
`quota`. The `loop` reason overlaps with `threads.loop.rejected`.
No metrics endpoint is exposed.

On `CIRCUIT_OPEN`, stop the current attempt
(`retryable=false`). The server pauses only this tool across sessions.
`retryAfterSeconds` gives the remaining pause rounded up. If a probe is
already running, the delay is unknown. The next eligible call after the
pause runs once without a retry. A successful probe restores normal reads.
Local refusals increment `threads.read.rejected` with reason `circuit`.

With sharing enabled, `CONCURRENCY_LIMIT_EXCEEDED` can also mean the
registry or the group is full. Owner checks already sent still count.
`threads.read.joined` counts callers joining a GET, not saved API calls.

In v0.19.0, an exhausted retry budget returns the original error and increments `threads.read.retry.skipped` with reason `budget`. A skipped retry spends no general quota. A new tool call from the agent still counts as a separate read.

In v0.19.0, `CONCURRENCY_LIMIT_EXCEEDED` increments the `concurrency` reason. Stop the current attempt (`retryable=false`, no suggested delay). Reduce parallel calls. The rejected exchange consumes no quota.

## Managed tokens in v0.19.0

| Symptom | Action |
|---|---|
| Startup fails | Check the numeric owner ID, absolute path and permissions (0700 directory, 0600 file). Stop competing clients. Never bypass a lock or edit the JSON. |
| A new environment token is ignored | The existing store takes priority. For error 190, follow [recovery](configuration.md#recovery-and-rollback) with a new path. |
| Renewal does not run | Check both flags, issue and expiry times and process uptime. An expired token needs reauthorization. |
| Codex discovery succeeds but calls fail | Reuse one MCP session. A second process cannot open the same file. See [client checks](../development/v0.4.0-review.md#client-checks). |


## Missing trends tool

HTTP exposes only eight reads. For local STDIO check the [flag and selected app directory](configuration.md#trending-topics),
file ownership, permissions and server version. Restart and inspect `tools/list`.
If the tool is present but access fails, check app eligibility and the configured
account ID. Keep tokens out of chat and do not automatically repeat a rejected call.
