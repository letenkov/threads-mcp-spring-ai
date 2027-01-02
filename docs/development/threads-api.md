# Threads API adapter

[Architecture](architecture.md) · [Tool examples](../en/tools.md) · [Token permissions](../en/meta-setup.md)

This page describes the requests made by [ThreadsApiClient](../../src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java)
for MCP tools and managed tokens. Use the [Meta collection](https://www.postman.com/meta/threads/collection/dht3nzz/threads-api)
to cross-check upstream changes before changing fixtures or fields.

## Country trends

The [local catalog](../../src/main/java/ru/letenkov/threadsmcp/mcp/TrendingCatalog.java)
accepts one uppercase country code. [TrendingTopicsClient](../../src/main/java/ru/letenkov/threadsmcp/client/TrendingTopicsClient.java)
uses a single GET to `https://graph.threads.com/v1.0/trending_topics?country_code=US`
for the US example. The app Bearer credential never goes in the URL. The optional
owner check shares the deadline and uses the user credential on its own route.
The list consumes both app and general quota. It has no automatic retries, post search
or pagination. See [fixtures](testing.md#trending-topics-adapter-fixtures-only).

## Outgoing replies (STDIO and Desktop)

[Research #169](../research/outgoing-replies.md) describes the user token and verification plan.
The local tool accepts only `limit` and `after`. Both `is_reply` and `is_reply_owned_by_me`
must be boolean true on every row. Reject the entire page on an invalid reply ID,
invalid linked ID or failed ownership check. Missing links map to null. Bound text to
4096 UTF-16 units, permalink to 2048, timestamp and media type to 64 each.
These are local output limits. No media or parent content is fetched.

## Search and mentions

The [v0.7.0 contract](search-and-mentions.md) extends PostTools. Search uses
`GET /keyword_search` with a separately encoded `q`, `search_mode` and `search_type`.
Mentions use `GET /me/mentions` with optional paired Unix timestamps. Both reuse
the profile guard, the fixed fields from the individual post request, page limits,
opaque cursor validation and the shared error mapper. The write permissions
cached by Desktop do not determine read access. Meta checks the token per request.

## Desktop publishing diagnostics

The standard ZIP shares [diagnostics](../../examples/experiments/desktop-preview/README.md#диагностика-ошибок)
with the private preview. Desktop write failures at the API boundary include
`stage`, nullable `httpStatus`, `apiErrorCode` and `apiErrorSubcode`. Only
nonnegative signed 32-bit integers from `error.code` and `error.error_subcode`
are retained independently. Missing or invalid values become `null`.
At `PUBLISH_CONTAINER` an HTTP 400 that would otherwise yield `INVALID_ARGUMENT`
becomes `PUBLISH_REJECTED` with `retryable=false`. Specific errors such as
`PERMISSION_DENIED` keep their codes. Transport failures and local validation
may lack response metadata. Never expose upstream messages, trace IDs,
headers, tokens or response bodies. Read tools and standalone writes
continue to return the original error fields.

## Fixed operations

All paths below are relative to `https://graph.threads.net/v1.0`. The client sends
the bearer token in the Authorization header. Redirects are disabled. Accept only
validated numeric IDs and encoded query values. Tools never take a URL or token.

| Tool | Method and path | Request details |
|---|---|---|
| `threads_get_profile` | GET `/me` | ID, username, name, biography and profile picture fields |
| `threads_get_threads` | GET `/me/threads` | Post fields and pagination |
| `threads_get_thread` | GET `/{threadId}` | Request post fields plus `username` in one call. Verify the returned ID. Missing, blank or non-string usernames map to `null` |
| `threads_get_insights` | GET `/me/threads_insights` or `/{threadId}/insights` | Map the metrics array to `metric`. Date bounds only for ACCOUNT without `followers_count` or `follower_demographics`. Send `breakdown` only for a standalone demographics request. Only POST supports `shares`. See [analytics mapping](advanced-analytics.md) |
| `threads_get_my_replies` | GET `/me/replies` | Local only. One page of verified owner replies with optional root and parent IDs |
| `threads_get_replies` | GET `/{threadId}/replies` | Direct replies and pagination |
| `threads_get_conversation` | GET `/{threadId}/conversation` | Flattened discussion and pagination |
| `threads_create_thread` | POST `/me/threads` | Form with `media_type=TEXT` and `text` |
| `threads_reply_to_thread` | POST `/me/threads` | Same form with `reply_to_id` |

Both writes continue with GET `/{containerId}?fields=status`. Only a ready container
advances to POST `/me/threads_publish` with `creation_id`. With an expected user ID,
the profile call checks the ID itself. Other data reads and container creation first
check the profile. The Desktop service also rechecks the account and any reply target before publishing.

## Response rules

- Page size is 1–50, default 25. A next link indicates another page. Return only the validated cursor. Never return the raw paging URL.
- Reject an oversized page, malformed required fields or a duplicate requested metric. Discard unrequested metrics. Preserve nulls and zeroes separately.
- [ApiErrorMapper](../../src/main/java/ru/letenkov/threadsmcp/client/ApiErrorMapper.java) maps Graph and HTTP failures. For `RATE_LIMITED`, [RetryAfter](../../src/main/java/ru/letenkov/threadsmcp/client/RetryAfter.java) parses decimal seconds or an [HTTP date](https://www.rfc-editor.org/rfc/rfc9110.html#section-5.6.7) using the client clock. Round positive fractions up. Missing, invalid, nonpositive or expired values and delays beyond 2,147,483,647 seconds use a fixed 60-second fallback. In v0.17.0, `CIRCUIT_OPEN` can also carry a delay. See the [error catalog](../en/troubleshooting.md).
- [MetaQuotas](../../src/main/java/ru/letenkov/threadsmcp/client/MetaQuotas.java) shares three independent cooldowns across sessions and Desktop publishing clients in one server process. Threads API calls also share a local limit of 60 dispatches per rolling minute, including owner checks and failed attempts. Token endpoints and Facebook Page calls use cooldowns only. CDN downloads are outside these counters.
- Check before owner verification without reserving capacity. Acquire a slot atomically for each dispatch. Respect the later of the quota deadline and the next available slot. Local refusals never extend a cooldown. Restarting clears all counters.
- [ReadRetry](../../src/main/java/ru/letenkov/threadsmcp/client/ReadRetry.java) allows one extra GET for profile, post, posts, direct and outgoing replies, conversation, mentions, insights and search. Only HTTP 502, 503 and 504 without a Graph error field or `Retry-After` qualify. Transport exceptions, quota errors and cancellations never trigger a retry. The retry reuses the token snapshot and acquires its own quota slot.
- Servers can share an in-flight main GET after separate owner checks. Require the same normalized tool call, owner scope and immutable credential generation. Joined callers spend no main GET or retry quota. Completed reads are never cached.
- In v0.17.0, check the per-tool circuit before owner verification and recheck admission before each dispatch. Count one final outcome per read. HTTP 500/502/503/504 without a Graph error and transport timeouts count as failures. Local deadline expiry, cancellation, quota errors and Graph errors are excluded. Probes never retry.
- In v0.17.0, up to five automatic retries share a rolling 60-second window per process. The retry and general quota are charged together under the same lock. If only the retry budget is exhausted, return the original failure. Manual tool calls remain separate reads.
- Servers share four read permits across sessions by default. Each owner check, main GET and retry needs a permit before quota admission. A busy server returns `CONCURRENCY_LIMIT_EXCEEDED` without queuing. Cancellation keeps the permit occupied until the exchange exits.
- In v0.17.0, [ReadDeadline](../../src/main/java/ru/letenkov/threadsmcp/client/ReadDeadline.java) starts one monotonic read budget before the initial quota check. Check the remaining time under the quota lock before spending a slot. The owner check, main GET and retry share this budget. Transport timeouts still apply to each request.
- Expiry or interruption ends the wait with `UPSTREAM_TIMEOUT`. Interrupt the worker and discard late results. A request already handed to the transport still counts toward quota. The owner check, token operations and publishing steps never receive automatic retries under this policy.
- A failed POST can have an unknown outcome, including a transport timeout or an unusable success response. The publishing service disables retries for mapped failures and preserves a known container ID. Never infer success from the container ID.
- Use [synthetic fixtures](../../src/test/resources/fixtures) in tests. Never copy a live response, real access token or paging link into fixtures.

<a id="desktop-reply-target-in-p4--fixtures-only"></a>

## Desktop reply target

The [post detail request](https://www.postman.com/meta/threads/request/34203612-416ad6d2-214e-415a-bfe4-98c959fe25ad)
uses a numeric media ID. Meta's [reply examples](https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api?entity=request-34203612-74fb48b1-ad1a-480e-b200-4dcdb8126a2f)
show an author, a reply flag, the root post and the immediate parent.
The [reply creation request](https://www.postman.com/meta/threads/request/34203612-7abb4419-a216-4e06-8027-f9f4fcf8bee9)
addresses the selected reply itself.

Desktop uses a private projection on `GET /{threadId}` with
`id,username,text,is_reply,root_post,replied_to`. The P5 read-only check
confirmed this projection for one post and one direct reply. The post had
`is_reply=false` and no relationship objects. The reply had both expected IDs. Keep the public read
schemas unchanged. Require an explicit boolean and the exact requested ID.
For a comment require both relationship IDs. Reject missing or contradictory
context. The form quotes the target text separately from the outgoing text.
Read the target again after confirmation and before the publish request.

### Desktop scope verification

Only Desktop import mode uses Meta's [Threads token debugging request](https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api?entity=request-34203612-e9a7f46e-e48c-4987-a203-22fb25a4b604).
After the independent owner check, the client sends the same token as a Bearer
credential and as the encoded `input_token` on `GET https://graph.threads.net/debug_token`.
Never log the URL, headers or response. No app secret is needed for the
[account tested in P5](v0.5.0-plan.md#результаты-p5). The earlier
`GET /v1.0/me/permissions` error did not establish the permissions.

- Require HTTP 200, a valid token, matching user ID, future Unix expiry and
  an array of scope names. Retain only the four grants used by Desktop.
- Import and automatic renewal store the result with the new token. Each
  Desktop process also checks a generation loaded from disk on first use,
  even if it already has scopes. This also covers existing v2 stores.
  The process caches that result in memory without rewriting the generation.
- A failed diagnostic leaves grants unknown. Reads can still use the
  independently verified token. Restart the process to check again.
  The next generation gets a separate check. This is not a continuous
  check for revocations. Meta can still reject individual requests.
- Desktop posts require `threads_basic` and `threads_content_publish`.
  Replies also require `threads_read_replies` and `threads_manage_replies`
  under the local policy. Missing grants stop the fixture before confirmation.
  Production Desktop writes remain disabled.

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

## Local image simulation

The development ZIP defaults to in-memory simulation with synthetic grants.
Explicit [live mode](../en/images.md#live-image-publishing) uses the same steps.
[ImagePublisher](../../src/main/java/ru/letenkov/threadsmcp/client/ImagePublisher.java)
constructs the transport for a single operation. Live publishing checks the Threads
write grant before reserving a journal entry. Both modes use
[ImageApi](../../src/main/java/ru/letenkov/threadsmcp/client/ImageApi.java)
to verify both account IDs before uploading.
The [owner CLI](../en/images.md#connection-check) in v0.17.0 uses only the Threads and Facebook
GET /me calls in this order, with a separate read confirmation and no retries.
The first failed identity stops the sequence. The CLI prints a stage and, when available, an enumerated reason.
Publication diagnostics can also include numeric HTTP and Graph codes. Upstream messages and bodies
stay private. Facebook enforces Page permissions. Local tests do not establish live eligibility.

| Destination | Request | Required evidence |
|---|---|---|
| Facebook Graph v27.0 | GET `/me?fields=id` | Configured Page ID and, in simulation, a synthetic Page grant |
| Facebook | POST `/{page}/photos` | Multipart `source` with a generic filename, `published=false`, `temporary=true`. No local path or caption. Require a numeric photo ID |
| Facebook | GET `/{photo}?fields=id,from,images` | Same photo, `from.id` equal to Page, source with matching dimensions |
| Facebook CDN | GET source | Anonymous, verified route, matching decoded image |
| Threads v1.0 | GET `/me?fields=id,username` | Configured ID and consistent username before writes and checks |
| Threads | POST `/me/threads` | Encoded IMAGE form with `image_url` and optional exact `text` |
| Threads | GET `/{container}?fields=id,status` | Same ID, at most four reads within the 30-second publication budget. Only FINISHED permits publication |
| Threads | POST `/me/threads_publish` | Only `creation_id` from this operation. Numeric post ID required |
| Threads | GET `/{post}?fields=id,username,media_type,media_url,text` | Same ID, author, IMAGE and exact caption. Compare anonymous CDN download before and after cleanup |
| Facebook | DELETE `/{photo}` | Recheck Page and object ownership. Require boolean success. No retry |

The Page fixture requires CREATE_CONTENT and the three scopes listed in
[Meta Page Photos](https://developers.facebook.com/docs/graph-api/reference/page/photos/).
[Photo fields](https://developers.facebook.com/docs/graph-api/reference/photo/)
describe `from` and `images`. The adapter uses the v27.0 path from the previous experiment. Verify actual
permissions, ownership fields, deletion and platform policy on that version before live use.
Threads fixtures require threads_basic and threads_content_publish.
See Meta's [image request](https://www.postman.com/meta/threads/request/34203612-c5844b32-22e8-4c0c-9564-2694cede8304),
[container status](https://www.postman.com/meta/threads/request/34203612-72c20362-5b0c-4f14-b9cd-4315ff91cd85)
and [Threads collection](https://www.postman.com/meta/threads/documentation/dht3nzz/threads-api).

CDN requests allow HTTPS subdomains of fbcdn.net and, for Threads only,
cdninstagram.com. Reject explicit ports, fragments, credentials, redirects,
mixed private or reserved DNS answers and peer mismatches. Select only IPv4 answers and pin one public address.
The live adapter connects directly to that address and checks the peer and
TLS hostname. HttpCore handles a single HTTP/1.1 exchange without replay.
Response limits are 64 KiB for Graph and 8,000,000 bytes for images.
The workflow and transport share a monotonic clock. The initial 30 seconds
include identity checks, staging, container polling and publishing. Only a
confirmed post ID enables new limits for VERIFY (15 seconds), CLEANUP (20)
and RECHECK (15). A pre-publication discard uses the initial deadline.
All network operations stop at the current deadline or 80 seconds overall,
whichever comes first. DNS and connect limits remain four seconds each,
read timeout six seconds and socket lifetime ten seconds.

The timeout reason can be `BUDGET_TIMEOUT`, `DNS_TIMEOUT`, `CONNECT_TIMEOUT`,
`TLS_TIMEOUT`, `EXCHANGE_TIMEOUT`, `RESPONSE_TIMEOUT` or `SOCKET_TIMEOUT`.
Live results carry `timing` at the top level and simulations under
`simulation.timing`. Durations use whole milliseconds. Stage totals include
guards and journal work. The last transport attempt excludes separate CDN
resolution. Timing data contains no URLs, credentials or response bodies.

Image publication allows one additional TLS setup across all bodyless GETs
when the first attempt stops with `TLS_BEFORE_SEND` without an HTTP status.
The one-second pause must fit the current budget. Permissions, interruption,
the journal and deadline are checked before and after the pause. The request
is unchanged, including any pinned CDN address. Graph DNS and TLS checks still
apply. No other error, POST, DELETE or standalone identity check qualifies.
No HTTP request is replayed.

For CDN responses only, the JPEG parser accepts one APP2 segment
before the frame if its entire 470-byte payload matches the recorded SHA-256
fingerprint. This includes the ICC label, part numbers and the specific 456-byte
uRGB profile. A profile name alone is insufficient. After validating the entire
stream, the comparison strips this segment from an in-memory copy before
ImageIO decodes it. No arbitrary color conversion is attempted. Local files
continue to reject APP2. Unknown or repeated profiles stop comparison.

For CDN comparison only, the decoder also accepts eight-bit progressive
JPEG with component IDs 1, 2 and 3. It checks up to 16 scans and requires
every coefficient to reach full precision. A progressive image may carry
one pre-frame APP13 segment with the Photoshop 3.0 and 8BIM signatures,
18 to 4096 payload bytes, mutually exclusive with APP2. The decoder strips
this block in memory without interpreting its contents. Local inputs still
reject progressive JPEG and APP13.

The comparison requires equal dimensions after orientation and exact PNG
pixels. JPEG comparison limits absolute RGB error to 96 per channel sample
and a mean of 5 over the image. An 8×8 tile with mean error above 16 and
at most 20 must pass two additional checks for chroma loss at sharp edges.

- Within each 2×2 group, sum signed differences separately for R, G and B.
  The sum of the absolute values of these totals over the tile must average
  at most 16 per original channel sample.
- Absolute luma error (0.299 R + 0.587 G + 0.114 B applied to signed differences)
  must stay at or below 44 per pixel and average at most 10 over the tile.

Partial tiles use their actual pixel counts. Tiles above 20 always fail.
These experimental limits can miss subtle changes or reject legitimate
recompression. The live path uses the same checks. Local JPEG tests do not
establish how a specific CDN image was encoded.
