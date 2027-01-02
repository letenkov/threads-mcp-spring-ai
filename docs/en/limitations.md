# Capabilities and limits

[Documentation](../README.md) · [Русский](../ru/limitations.md) · v0.18.0

**Desktop v0.18.0.** The [local ZIP](publishing.md) supports confirmed
text posts and replies, a 24-hour duplicate window and a private journal.
[Manual checks on macOS](../development/v0.5.0-review.md) covered interactive
sessions. Scheduled execution remains unverified.

| Area | Behavior in v0.18.0 |
|---|---|
| [Trends](configuration.md#trending-topics) | Local STDIO and Desktop opt-in only. Separate App Access Token. BR, JP, TW, US, VN. Unavailable over HTTP. |
| [Local ZIP](plugin-installation.md) | STDIO with optional publishing, shared storage, external Java 21. Previous version tested on macOS. Linux installation unverified. No native Windows support |
| Transport | Local STDIO by default. Optional [Streamable HTTP](streamable-http.md) for one owner, read-only |
| Read limits | Four outbound exchanges and five automatic retries per rolling minute by default within one process. Sharing is opt-in. Replicas have independent limits. |
| Identity | One account per process. Optional [token renewal](configuration.md#managed-tokens) on macOS and Linux. No built-in OAuth callback or account switch |
| Read access | Profile, posts, selected metrics, replies and conversations within the token's permissions. [Search and mentions](tools.md#threads_search_posts) require separate permissions. Searching other accounts’ public posts requires Meta approval of `threads_keyword_search` for the app |
| Write access | Two opt-in text tools over STDIO only. Desktop also supports [one image](images.md). No video, scheduling, editing or post deletion. Only Desktop requires a client form and maintains a local publication journal |
| [Desktop publishing](publishing.md#one-publication-at-a-time) | One operation per process, including confirmation time. An overlapping call returns `PUBLISH_BUSY`. There is no queue. |
| Pagination | Default 25, maximum 50 per page. No automatic page traversal. `after` accepts 1–1024 ASCII letters, digits or `_+./=-`, excluding a leading `//` |
| Insights | Separate account and post targets. Only account metrics other than `followers_count` and `follower_demographics` accept dates. [Demographics](tools.md#threads_get_insights) require at least 100 followers and one breakdown per call. No stored history |
| Timeouts | Per HTTP request, 5 s connect and 30 s read by default. A single tool call may make several requests |
| Platform checks | Tested locally on macOS and in Linux CI. Windows and interactive write approval in Codex remain unverified |

## Text length

The service rejects blank text and counts up to 500 units. It counts emoji clusters by UTF-8 bytes and other text by Unicode code points. A single visible emoji can consume several units. Whitespace and line breaks are preserved. Meta makes the final decision. See [publishing](publishing.md).

## Reading data

The server limits each page, not the total number you may request. Stop when `nextCursor` is null. Do not assume a quota size from the page limit. Availability depends on Meta, the account and the token. Treat `null`, an omitted metric and a measured zero as different results. See [tool examples](tools.md) and [rate limits](troubleshooting.md).

[Version roadmap](../ROADMAP.md) · [Verification history](../development/v0.18.0-review.md)
