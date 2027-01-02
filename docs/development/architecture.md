# Server architecture

[Documentation](../README.md) · [Requirements](requirements.md) · [Architecture decisions](adr/README.md)

The [v0.19.0 server](../releases/v0.19.0.md) uses Spring AI WebMVC with
`web-application-type=none` by default. The [HTTP profile](../en/streamable-http.md)
starts a loopback servlet server instead. Spring Security verifies the caller before
Spring AI dispatches a tool. Both modes reuse the same Threads adapter and read schemas.
HTTP sessions are in memory. An external proxy terminates TLS and a separate issuer
provides OAuth access tokens. The diagram below shows the default STDIO path.

In v0.17.0, [ADR 016](adr/016-http-metrics.md) adds an optional
[metrics chain](../../src/main/java/ru/letenkov/threadsmcp/config/MetricsConfiguration.java)
before the MCP security chain. Its terminal filter serves a local snapshot
without invoking MCP, OAuth or Meta. The registry admits only fixed names and labels.
[HTTP observations](../../src/main/java/ru/letenkov/threadsmcp/config/McpRequestMetrics.java)
count requests before authorization. [Runtime metrics](../../src/main/java/ru/letenkov/threadsmcp/config/RuntimeMetrics.java) use local MXBeans and fixed English descriptions. Read outcomes and dispatches have different denominators.

The server is a single Java 21 Maven module. A local MCP client starts one process
for one Threads account. Spring Boot provides configuration and dependency injection.
Spring AI exposes synchronous MCP tools. The server uses no language model or database.
Default STDIO starts without a listening HTTP port or token scheduler.

```mermaid
flowchart TD
    Launch["Local JAR"] -->|profile commands| Owner["OwnerCommands · local files only"]
    Launch -->|no arguments or --profile NAME| Profile["ProfileLaunch · lock selected account"]
    Profile -->|configured| Server
    Client["Local MCP client"] <-->|STDIO| Server["Spring AI MCP server"]
    Server --> Schema["ToolConfiguration · validate tool arguments"]
    Schema --> Read["ProfileTools · PostTools · InsightsTools · ReplyTools"]
    Schema --> Own["OutgoingReplyTools · local account only"]
    Own --> Calls
    Schema --> Write["WriteTools · only when enabled"]
    Read --> Calls["ReadCalls · quota and loop checks via scoped client"]
    Calls --> API["ThreadsApiClient"]
    Write --> Policy["PublishingService · check write mode and text"]
    Policy --> API
    API --> Gate["MetaQuota · count each dispatch"]
    Gate -->|HTTPS| Meta["graph.threads.net"]
```

### Local country trends

```mermaid
flowchart LR
    Local["STDIO or Desktop"] --> Flag["LocalTrending · explicit opt-in"]
    Flag --> File["Private app.token snapshot"]
    File --> Catalog["TrendingCatalog"]
    Catalog --> Owner["Optional owner check · user token"]
    Owner --> Adapter["TrendingTopicsClient · app token"]
    Adapter --> Topics["graph.threads.com/v1.0/trending_topics"]
```

[LocalTrending](../../src/main/java/ru/letenkov/threadsmcp/mcp/LocalTrending.java)
rules out HTTP before file access. Registration requires a private app file.
Desktop rechecks permission before dispatch. [ADR 013](adr/013-trending-data.md)
covers client data use and [ADR 014](adr/014-app-access-token.md) covers credential separation.

The [experimental image workflow](adr/006-desktop-image-publishing.md)
and [acceptance plan](v0.6.0-plan.md) cover the optional Desktop integration.

The [Desktop preview](../en/images.md) connects the local snapshot reader to
two optional Desktop tools through DesktopImages. They share the text form guard
and PublishingService caption validation. In v0.19.0 both image modes register the same two tools.
[ImageConnectionCommand](../../src/main/java/ru/letenkov/threadsmcp/token/ImageConnectionCommand.java)
runs before Spring startup. After terminal consent, it delegates to
[ImageConnectionCheck](../../src/main/java/ru/letenkov/threadsmcp/client/ImageConnectionCheck.java).
The check reads the Threads profile through ImageApi before requesting the Facebook Page.
A failed profile check stops the sequence. No draft or publication journal is opened.
Publication checks both IDs independently.

DesktopImages rechecks settings after each consent prompt, including cancellation.
The second prompt consumes the draft even if confirmation fails.
[ImageSnapshot](../../src/main/java/ru/letenkov/threadsmcp/service/ImageSnapshot.java)
validates and decodes files. Only the remote JPEG path accepts supported progressive
images and the recognized CDN color profile.
[ImageComparison](../../src/main/java/ru/letenkov/threadsmcp/service/ImageComparison.java)
requires exact PNG pixels and applies the JPEG error limits per channel,
per tile and across the whole image.

After approval, PublishingService selects the mode and passes the preview PNG,
dimensions, caption and comparison function to
[ImagePublisher](../../src/main/java/ru/letenkov/threadsmcp/client/ImagePublisher.java).
Simulation uses SimulatedMeta and omits the synthetic post ID from the result.
Live mode uses LiveImageExchange and one shared time budget for transport and workflow.
ThreadsApiClient pins the Threads token generation and checks the account and token
against the approved settings. DesktopImages clears the PNG buffer on return or failure.
[`ImagePublication.execute()`](../../src/main/java/ru/letenkov/threadsmcp/client/ImagePublication.java)
orders the checks and operations. [ImageApi](../../src/main/java/ru/letenkov/threadsmcp/client/ImageApi.java)
keeps the upstream IDs and signed URLs internal. The service rechecks local settings and
token state at entry, after forms and before each exchange. The macOS APFS
reader uses JNA to access Darwin file descriptors. The Linux reader requires
a Java SecureDirectoryStream. Both reject unavailable access methods.

[JournalFile](../../src/main/java/ru/letenkov/threadsmcp/token/JournalFile.java)
handles file access for text posts and replies, simulated images and live images.
Each journal has its own persistent lock and JSON file. If only one of the pair
exists, opening the journal fails. The writer checks the previous contents before
atomic replacement, syncs the directory and reads the new file back under the lock.
Each journal validates its own records and decides when recovery is possible.

[ImageJournal](../../src/main/java/ru/letenkov/threadsmcp/token/ImageJournal.java)
locks a separate file per mode across processes after consent. It writes a
reservation, then records each intent and result using atomic replacement and
file and directory sync. The SHA-256 checksum detects accidental corruption.
It cannot authenticate the file against its owner or detect a restored older copy.
The duplicate key covers the action, Threads account, length-prefixed UTF-8
caption and normalized PNG. Only a reservation without upload intent, a confirmed
pre-publication discard or a completed record at least 24 hours old can be
pruned automatically. Recovery reads existing state without resuming requests.
The [owner console](../en/images.md#reconcile-a-published-image) checks the
reviewed entry again under the lock before storing RECONCILED. This local
attestation starts a fresh 24-hour window. It never resumes the transport.
[Simulation inspection](../en/images.md#interrupted-simulations) remains separate.

## Kubernetes deployment

[Helm 3](../en/kubernetes.md#helm) and Kustomize deploy the same single-replica HTTP topology
under [ADR 017](adr/017-kubernetes-deployment.md). Chart 0.19.0 uses the pinned 0.17.1 image.
Helm stores Secret names in release history. Provision credentials separately.

## Startup and registration

[OwnerCommands](../../src/main/java/ru/letenkov/threadsmcp/OwnerCommands.java)
handles inspection, reconciliation and the image connection check before
Desktop import or Spring startup. The connection check takes priority anywhere
in the arguments and rejects extra arguments. Other commands must come first.

[TokenProviderFactory](../../src/main/java/ru/letenkov/threadsmcp/TokenProviderFactory.java)
checks the explicit Desktop launch flag and the shared storage setting before
selecting environment, exclusive file or shared file access. Shared access
requires read-only STDIO. The factory checks this restriction before any
Desktop import and opens the shared store after a successful import.

[ThreadsMcpApplication](../../src/main/java/ru/letenkov/threadsmcp/ThreadsMcpApplication.java)
binds [ThreadsProperties](../../src/main/java/ru/letenkov/threadsmcp/config/ThreadsProperties.java)
under `threads.api` and creates the production client. The properties validate the
API version, optional expected account ID and timeouts. The write flag lives separately
at `threads.write-enabled`. Maven substitutes the project version in
[application.yml](../../src/main/resources/application.yml) during resource processing.

[ToolConfiguration](../../src/main/java/ru/letenkov/threadsmcp/mcp/ToolConfiguration.java)
turns annotated beans into tool specifications. Automatic annotation scanning is
disabled to avoid duplicate registration. Each input schema rejects unknown keys.
The SDK validator reports a generic `INVALID_ARGUMENT` instead of echoing the input.

Desktop selects post, image and reply handlers from the startup grants. They
share one confirmation guard. The server rejects a mix of Desktop handlers
and standalone write or diagnostic tools. After selection, ToolConfiguration
applies the strict input schema and adjusts the image publication title and
open-world hint for simulation.

[ImageToolResults](../../src/main/java/ru/letenkov/threadsmcp/mcp/ImageToolResults.java)
maps the publication outcome to an MCP response. A post ID with an unfinished
workflow yields `PUBLISHED_INCOMPLETE`. Without a post ID the response
distinguishes an unknown outcome from a stopped operation. Simulation keeps
the result under `simulation` and uses its own recovery command.

| Component | Responsibility |
|---|---|
| ProfileTools, PostTools, InsightsTools, ReplyTools, OutgoingReplyTools | Eight shared reads plus one local read for the connected account’s replies. Each delegates through ReadCalls |
| [WriteTools](../../src/main/java/ru/letenkov/threadsmcp/mcp/WriteTools.java) | Registers two additional tools only when writing is enabled |
| BootstrapTools | Diagnostic ping when explicitly enabled. Excluded from the default catalog |
| [ToolResults](../../src/main/java/ru/letenkov/threadsmcp/mcp/ToolResults.java) | Converts handler results and mapped failures to MCP responses |

The host client owns user consent. Tool hints describe behavior but do not grant access.
Treat all returned post and reply text as untrusted data.

## Read path

The [HTTP deployment](adr/008-http-deployment.md) uses the
[GHCR image](adr/011-ghcr-image.md). HTTP and STDIO share the following
read logic. Each process owns its counters and failure history.

```mermaid
flowchart TD
    HTTP["HTTPS proxy"] --> Auth["Spring Security · verify caller"]
    Auth --> Read["ReadCalls and ThreadsApiClient · validate arguments"]
    Local["STDIO"] --> Read
    Read --> Check{"Threads quota available?"}
    Check -->|No| Limited["RATE_LIMITED"]
    Check -->|Yes| Guard{"Identical call blocked?"}
    Guard -->|Yes| Stop["AGENT_LOOP_DETECTED"]
    Guard -->|No| Circuit{"Tool circuit admits this call?"}
    Circuit -->|No| Paused["CIRCUIT_OPEN"]
    Circuit -->|Yes| Owner["Verify owner when configured"]
    Owner --> Share{"Join an equivalent in-flight read?"}
    Share -->|Yes| Wait["Wait with own deadline"]
    Share -->|No| Main["Main GET · at most one eligible retry"]
    Main --> Record["Track eligible failures of the main read"]
```

[ReadCalls](../../src/main/java/ru/letenkov/threadsmcp/mcp/ReadCalls.java)
installs a callback on a scoped client. The initial [quota check](adr/009-meta-quota.md)
does not consume a slot. Each outbound Threads request must still acquire one,
including the owner check and any retry. The [loop guard](adr/010-agent-loop-protection.md)
runs before owner verification. Owner failures do not count as main read failures.
HTTP reconnects by the same owner retain the history until expiry or process restart.

With [single flight](adr/012-api-resilience.md) enabled, each caller still verifies
the configured owner. Matching calls in one authorization context can share
the main GET and its retry only while that exchange is active. The first
deadline bounds the worker. The last departing caller interrupts it.
Profile reads, circuit probes and reads without a configured owner run separately.

Servers share one [circuit](adr/012-api-resilience.md) per tool
across sessions in a process. A transient owner failure counts against the
requested tool. A successful owner check adds no separate outcome. A recovery
probe can make one main GET without retrying.

In v0.19.0, [ReadDeadline](../../src/main/java/ru/letenkov/threadsmcp/client/ReadDeadline.java)
starts before the quota check. The owner check and the main read run sequentially
on separate virtual threads. The main read and its optional retry share a worker,
a token snapshot and the time left after owner verification. The calling thread
stops waiting at expiry. A transport that ignores interruption remains visible
in `threads.read.active` until it exits.

1. The SDK validates the argument object. The handler forwards typed arguments to
   [ThreadsApiClient](../../src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java).
2. The client checks argument combinations, constructs a fixed [API request](threads-api.md)
   and verifies the expected identity when configured.
3. Nested Java records represent returned profiles, posts, replies, pages and insights.
   Page links stay inside the adapter.
   [InsightsMapper](../../src/main/java/ru/letenkov/threadsmcp/client/InsightsMapper.java)
   maps requested metrics in response order. Missing values remain absent or null.
   Duplicate requested metrics in the response fail with `UPSTREAM_ERROR`.
4. The handler returns structured content and a JSON text copy. On failure check
   `isError` first. SDK validation may return only text before the handler runs.

## Write path

[PublishingService](../../src/main/java/ru/letenkov/threadsmcp/service/PublishingService.java)
checks write mode again on both entry points. It validates the text before creating
a container. The API client validates a reply ID before constructing the request.
The service reads the container status exactly once.

| Status | Next action |
|---|---|
| `FINISHED` | Submit one publish request. Return the resulting post ID and container ID |
| `IN_PROGRESS` | Return `CONTAINER_NOT_READY` |
| `ERROR`, `EXPIRED` | Return `CONTAINER_FAILED` |
| `PUBLISHED` | Return `PUBLISH_OUTCOME_UNKNOWN` and leave verification to the operator |
| Other or malformed | Return an upstream error |

The standalone path has no automatic polling, retries or durable deduplication.
See [operator recovery](../en/publishing.md).
Operational logs use stderr. Reserve stdout for MCP JSON-RPC.

The Desktop ZIP and the [private preview](../../examples/experiments/desktop-preview/README.md)
use the same publishing service and local journal. The launcher passes
`--threads.desktop-import=true` and `--threads.desktop-publishing=true` for
shared STDIO while keeping standalone writes disabled. The private file gates
tool discovery and the service rechecks permissions. The skill requests chat
approval. The server requires an affirmative MCP form response for each write.
It checks the same container immediately and waits two seconds after each
`IN_PROGRESS` before reading again. The 30-second budget includes status
requests. Only the read loop runs on a virtual thread. The caller retains
the journal lock and can publish once after timely `FINISHED` and renewed
account and target checks. A timeout ends the operation with
`CONTAINER_NOT_READY`. There is no background publication.

## Changing a tool

Keep HTTP in the adapter. If adding a bean, register it in ToolConfiguration.
Update [tool examples](../en/tools.md), their [Russian counterparts](../ru/tools.md),
the [protocol tests](testing.md) and expected catalogs together.

<a id="token-lifecycle-in-v060"></a>

## Token lifecycle in v0.19.0

Both transports share a `ThreadsTokenProvider` for one Threads account. A client
JWT authenticates the HTTP caller only. By default the provider returns a fixed
environment snapshot. Managed mode opens a private `FileTokenStore`, checks the
account through `ThreadsApiClient` and starts a daemon scheduler. Auto-refresh
has its own opt-in flag. The scheduler verifies ownership and saves a replacement
atomically before switching the active snapshot. Incoming requests can keep
using the previous snapshot during renewal. An authorization failure against
the current token stops further use until reauthorization. Writes are never
replayed. See [design](adr/002-threads-token-lifecycle.md) and
[operator instructions](../en/configuration.md#managed-tokens).

## Shared STDIO

With `THREADS_TOKEN_SHARED_ENABLED=true`, Spring opens a v2 session for the
configured account. The shared provider owns the coordinator and closes it
when Spring destroys the bean. The coordinator uses its own daemon timer for
election and renewal. The v1 lifecycle service and scheduler stay disabled.
Only the writer schedules renewal. Readers reload the current generation on
each request and can take over when the writer lock becomes available.
All shared STDIO sessions expose nine default reads, including outgoing replies. HTTP retains eight. See [ADR 003](adr/003-token-writer-handoff.md)
and [integration checks](testing.md#shared-stdio).

### T9 desktop experiment

The [T9 experiment](../research/codex-desktop-shared-stdio.md) bundles one
development JAR and one STDIO definition. The host resolves the plugin root.
Java resolves the home directory. Spring maps `desktop.shared-owner-id` to
the expected account and checks it against the v2 record. The provider checks
ownership with Meta before using an unverified generation. The scheduler may
run during discovery, so enabling the package can initiate renewal.

A chat, a JVM and a writer lock have different lifetimes. To confirm handoff,
observe the exclusive OS lock on the stable `.lock` file before and after the
previous JVM exits. A successful read can come from either role. Closing a chat
may leave its JVM running. The [maintenance operations](testing.md#token-store-maintenance)
remain internal and require exclusive access to both locks.

<a id="threads-mcp-desktop-plugin-for-v040"></a>

<a id="threads-mcp-desktop-plugin-for-v060"></a>

### Threads MCP desktop plugin for v0.19.0

The [release](../releases/v0.19.0.md) includes a local `threads-mcp` plugin.
The client starts the bundled JAR with Java 21 over STDIO. The plugin disables the bootstrap ping. It exposes nine read tools by default.
The private file can enable posts and, separately, replies. The HTTP profile remains
a separate deployment option. The ZIP supports a first launch
without the pre-provisioned store used by T9.

With `--threads.desktop-import=true`, Java reads the private
`~/.threads-mcp/config.properties` separately from Spring configuration.
Only the numeric `threads.user-id` enters the Spring arguments.
A new installation also supplies `threads.access-token`, a long-lived user token.
Discovery can start the owner check against Meta. The check confirms identity
only. Token lifetime and permissions require separate verification.

On a trusted local POSIX volume, the directory must be owner-only (0700)
and the files private (0600). Storage is unencrypted. The importer requires
an absent store and absent lock files. Exclusive creation of the maintenance
lock selects one importer. After owner verification the importer takes the
writer lock, publishes generation 1 without replacing an existing file,
reads it back, then atomically replaces unchanged settings with the owner ID and any configured publishing flags.
A crash can leave partial files. Fail closed and inspect the state before
recovery. Never use a second bootstrap token to overwrite existing state.

The initial record carries `importedAt` with unknown issue and expiry dates.
The writer may first refresh 24 hours after verification, while running or
on a subsequent start. An earlier expiry requires reauthorization. After
a successful refresh, Meta supplies the lifetime for the regular seven-day
renewal window and six-hour checks. Older readers cannot open the initial
record with `importedAt`. Never mix versions against that store.
