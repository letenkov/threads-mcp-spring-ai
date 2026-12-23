# Threads API adapter

[Architecture](architecture.md) · [Tool examples](../en/tools.md) · [Token permissions](../en/meta-setup.md)

This page describes the requests made by [ThreadsApiClient](../../src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java)
for MCP tools and managed tokens. Use the [Meta collection](https://www.postman.com/meta/threads/collection/dht3nzz/threads-api)
to cross-check upstream changes before changing fixtures or fields.

## Fixed operations

All paths below are relative to `https://graph.threads.net/v1.0`. The client sends
the bearer token in the Authorization header. Redirects are disabled. Accept only
validated numeric IDs and encoded query values. Tools never take a URL or token.

| Tool | Method and path | Request details |
|---|---|---|
| `threads_get_profile` | GET `/me` | ID, username, name, biography and profile picture fields |
| `threads_get_threads` | GET `/me/threads` | Post fields and pagination |
| `threads_get_thread` | GET `/{threadId}` | Check returned ID against the requested ID |
| `threads_get_insights` | GET `/me/threads_insights` or `/{threadId}/insights` | Map the metrics array to `metric`. Date bounds only for ACCOUNT |
| `threads_get_replies` | GET `/{threadId}/replies` | Direct replies and pagination |
| `threads_get_conversation` | GET `/{threadId}/conversation` | Flattened discussion and pagination |
| `threads_create_thread` | POST `/me/threads` | Form with `media_type=TEXT` and `text` |
| `threads_reply_to_thread` | POST `/me/threads` | Same form with `reply_to_id` |

Both writes continue with GET `/{containerId}?fields=status`. Only a ready container
advances to POST `/me/threads_publish` with `creation_id`. With an expected user ID,
the profile call checks the ID itself. Other data reads and container creation first
check the profile. The status lookup and publish step do not independently repeat that check.

## Response rules

- Page size is 1–50, default 25. A next link indicates another page. Return only the validated cursor. Never return the raw paging URL.
- Reject an oversized page, malformed required fields or a duplicate requested metric. Discard unrequested metrics. Preserve nulls and zeroes separately.
- [ApiErrorMapper](../../src/main/java/ru/letenkov/threadsmcp/client/ApiErrorMapper.java) maps Graph and HTTP failures. A numeric Retry-After can accompany a quota error. See the [error catalog](../en/troubleshooting.md).
- A failed POST can have an unknown outcome, including a transport timeout or an unusable success response. The publishing service disables retries for mapped failures and preserves a known container ID. Never infer success from the container ID.
- Use [synthetic fixtures](../../src/test/resources/fixtures) in tests. Never copy a live response, real access token or paging link into fixtures.

## Server-side credentials in v0.3.0

These operations use the fixed HTTPS host `graph.threads.net`. They are internal
to the server. No token-management tools are registered.

| Purpose | GET path | Authentication |
|---|---|---|
| Exchange on first startup | `/access_token` | `grant_type=th_exchange_token`, `client_secret`, `access_token` |
| Scheduled renewal | `/refresh_access_token` | `grant_type=th_refresh_token`, `access_token` |
| Verify the candidate account | `/v1.0/me?fields=id` | Candidate Bearer, expected owner ID |

The first two requests omit the Authorization header. Never log their URLs or
response bodies. Meta error 190 maps to `NOT_AUTHORIZED`. A rejected current
credential requires [reauthorization](../en/configuration.md#recovery-and-rollback).
