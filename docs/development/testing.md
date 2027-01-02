# Test the server

[Build prerequisites](building.md) · [Test cases TC-01–15](../archive/v0.1.0/test-strategy.md) · [CI workflow](../../.github/workflows/ci.yml)

Run commands at the repository root with Java 21 and Python 3. Use a shell without
real Threads credentials. Automated checks require no Meta account. Maven may download
the wrapper distribution and dependencies.

See the [v0.17.0 monitoring plan](v0.17.0-plan.md) for existing meter coverage and JAR and Docker checks.

Verify [plain Kubernetes manifests](v0.18.0-plan.md) first, then repeat the same Minikube checks for the [Helm chart](v0.19.0-plan.md).

For the [local Helm chart](../../deploy/helm/threads-mcp/README.md), run
`python3 -B deploy/helm/check.py` with Helm and kubectl on PATH. It runs strict lint,
renders the chart and its archive, tests overrides and rejects invalid settings.
It compares the default resources with `kubectl kustomize deploy/kubernetes`
after accounting for ConfigMap name suffixes and the Helm Pod checksum.
No cluster or Meta connection is used.

For cluster tests, follow the [Minikube prerequisites](../en/kubernetes.md).
With Helm 3 on PATH, run `python3 -Bu deploy/kubernetes/lab/verify_helm.py`.
The [Helm runner](../../deploy/kubernetes/lab/verify_helm.py) packages the local
chart, then invokes install, upgrade, rollback and uninstall in an isolated
namespace. The disposable post-renderer adds fixture routing and metrics
collection outside the package. Check that the printed namespace disappears
after the run. The original `verify.py` command still tests kubectl.

To check an OCI download, use an empty directory and an independently recorded
SHA-256 of the packaged `.tgz` file. The OCI manifest digest identifies a
different object. Run the following only after the chart version is published
and the dedicated Minikube lab is ready.

```bash
archive_dir=$(mktemp -d)
chart_version=$(awk '$1 == "version:" {print $2}' deploy/helm/threads-mcp/Chart.yaml)
helm pull oci://ghcr.io/letenkov/charts/threads-mcp --version "$chart_version" --destination "$archive_dir" &&
python3 -Bu deploy/kubernetes/lab/verify_helm.py --download \
  "$archive_dir/threads-mcp-$chart_version.tgz" "${CHART_SHA256:?set the trusted archive checksum}"
```

The download check verifies the bytes and rendered manifests before Helm install.
It tests a fresh installation, synthetic reads, protected metrics, Grafana and
uninstall. Use the default mode for the upgrade, rollback and alert scenarios.

The full CI job `checks` downloads Helm 3.19.0 and kubectl 1.38.0 for Linux
AMD64 into a temporary directory. It verifies both SHA-256 checksums before
extracting or running the tools. Update both the URL and the checksum when
changing a tool version. Changes under `deploy/helm/` or `deploy/kubernetes/`
select the full check on pull requests and pushes to main. Documentation-only
runs and stable tag pushes skip this step. Stable release events run it again
before asset publication.

See the [v0.20.0 k6 test plan](v0.20.0-plan.md) for the planned comparison of standalone Java, Docker and Kubernetes.
Use those measurements in the [v0.21.0 production readiness plan](v0.21.0-plan.md) for outage and recovery tests.

## HTTP metrics in v0.19.0

Run `./mvnw -B --no-transfer-progress -Dtest=MetricsExportTest,ReadMetricsTest,ArchitectureTest,TokenLifecycleServiceTest test`.
The tests use a temporary private file and an ephemeral loopback port. Check the
disabled mode, bearer separation, local rejections versus external outcomes,
asynchronous completion and the seconds histogram. The [acceptance matrix](v0.17.0-plan.md)
also requires separate packaged and Docker checks before release.
Run the [alert fixtures and dashboard checks](../../deploy/monitoring/README.md)
against the isolated [JAR and image lab](../../examples/experiments/metrics-mcp/README.md).

## Local image recovery

Use a monotonic test clock to finish a 65-second operation with a confirmed
post after 29 seconds. Expire each later stage separately and check the
journal and request counts. A DELETE timeout must preserve DELETING and
report UNKNOWN. Check the timing object in the packaged STDIO simulation.

Simulate a single pre-dispatch TLS failure on the Page, photo and post image
reads during cleanup or recheck. Verify completion, shared retry exhaustion,
permission revocation and deadline expiry. Assert that no POST or DELETE has
a second connection attempt and that other failure codes stop immediately.

Use a synthetic journal. Exercise the four TLS failure phases during cleanup
and require a single deletion attempt with no replay. Check owner cancellation,
wrong IDs, concurrent updates, lock contention, storage failure, preservation
of IDs and the 24-hour boundary. A missing post ID cannot be reconciled.
The command requires an interactive console and never initiates a Meta request.

## Local verification

The [HTTP integration test](../en/streamable-http.md) needs an ephemeral port on
`127.0.0.1`. It generates temporary signing keys and uses a mock Threads client.

```bash
./mvnw -B --no-transfer-progress clean verify
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

### Outgoing replies (#172)

Run the full checks above. To focus on the adapter and transport, use
`./mvnw -B --no-transfer-progress test -Dtest=ThreadsApiClientTest,MetaRequestBaselineTest,StdioTest,HttpTransportTest,ReadKeysTest`.
See [the contract and test plan](../research/outgoing-replies.md).

- Check that the [fixture](../../src/test/resources/fixtures/outgoing-replies.json)
  yields distinct root and parent IDs. The baseline counts one page GET and
  an extra profile GET only when owner verification is enabled.
- Check empty pages, cursor encoding, missing parents, forged ownership flags,
  permission failures, rate limits, timeouts and redaction. No parent GET is needed.
- Local builds expose nine default reads. Desktop with all features
  exposes 14 tools. HTTP must reject a direct call before any upstream read.

On 2026-12-30 a local mock with expected owner 99 and returned owner 42
stopped at the profile check with `PERMISSION_DENIED`. A separate size check
serialized `ToolResults.call` with both MCP representations, 4096 copies of
`Я` per reply and no permalink or cursor. Pages of 5, 25 and 50 items measured
83,608, 417,488 and 834,838 bytes. These are sample sizes, not protocol limits.
The same local run passed Maven clean verify (955 tests, zero skips), 93 Python
tests, four JAR smoke scenarios and the Desktop ZIP suite. The combined catalogs
across configurations contained 12 STDIO, 14 Desktop and 8 HTTP tools. Only the
two local catalogs included `threads_get_my_replies`. The branch carried
the v0.13.0 version string at that commit. These checks cover source builds only.
On 2026-12-30 a local read-only STDIO build at `a082591` passed an owner
account check with retries disabled. The first call returned five distinct
replies, including two with different root and parent IDs. A separate session
read two pages of five via `after` with no overlapping IDs. The cursor advanced.
Text and structured JSON matched on all three calls. The ownership checks
accepted the returned rows. No reply content, IDs or cursors were recorded.

The existing token had no local scope inventory. This test does not establish
the minimum permission set, completeness of the feed or behavior for deleted
parents. The earlier Desktop run used fixtures only.

For the [Desktop v0.14.0 account check](v0.14.0-review.md#client-checks), use
the local plugin with the owner's approval. Read five replies, then pass the
first page's `nextCursor` as `after` with the same limit. Compare reply IDs,
timestamps and cursors. For one nested reply with both IDs, call
`threads_get_thread` once per ID and match each result to the requested ID.
Allow missing links. Finally, pass `INVALID_CURSOR_TEST` as `after` and check
for `INVALID_ARGUMENT` with `retryable=false`. Do not retry or publish.
Record only counts and outcomes. Keep account data and cursors out of the report.

### Named profile verification (#164, #205)

Run `bash scripts/smoke_profiles.sh` after packaging the JAR. The script starts
Java with a temporary home, an empty executable search path and synthetic
credentials. It checks the first-run template, invalid arguments, missing
credentials, implicit and explicit `default`, and concurrent STDIO sessions.
The read-only process must list 9 tools while `--profile work` lists 11.
Changing or deleting a running profile must fail. After EOF only the stopped
profile becomes editable. A malformed managed store must fail without leaking
its contents or preventing a later restart. No tool calls or Meta requests
are needed. A successful managed login is outside this check.

Run `python3 -B -m unittest discover -s scripts -p 'test_local_profiles.py'`.
The [launcher tests](../../scripts/test_local_profiles.py) use temporary homes,
synthetic credentials and a Java stand-in. Two concurrent processes receive
distinct profile names. Invalid arguments and incompatible JARs must fail before exec. Java validates profile files under the profile lock.

On 2026-12-30 two local JAR processes also passed STDIO initialization and
catalog checks with separate manual profiles, synthetic tokens and write mode
off (8 tools) or on (10 tools). No tool was called in that check. The standard
STDIO smoke suite, 912 Java tests and 91 Python tests passed. Real owner
verification, first import and renewal against Meta were not exercised.

### Python launcher compatibility (#201)

Run `bash scripts/smoke_profiles.sh --python` from the checkout after packaging.
The test copies the launcher and JAR to a temporary root and pins the JVM home
there. Java manages the profiles. Python starts both STDIO sessions and
forwards only the selected account's variables. The test checks explicit
`--env-file`, cancellation, deletion, a fresh default template and an expired
v1 fixture. The expired token must fail locally without changing either file.
The direct JAR check remains independent of Python.

### HTTP read baseline

Run the optional [HTTP read baseline](api-resilience-baseline.md) with
`./mvnw -B --no-transfer-progress test -Dtest=HttpReadBaseline` to measure
request counts across five sessions, response sizes and local latency.
The fixture compares Micrometer calls, timer counts and owner/main/retry
dispatches against each tool's warmup, ten samples and one failed call.
Four main GETs stay active while the fifth session receives
`CONCURRENCY_LIMIT_EXCEEDED`. After release, the fifth session succeeds.
The test checks both identical and distinct IDs and verifies the gauge returns to zero.
[ReadMetricsTest](../../src/test/java/ru/letenkov/threadsmcp/client/ReadMetricsTest.java)
covers cancellation and cleanup after an exception.

Run `./mvnw -B --no-transfer-progress test -Dtest=ReadConcurrencyTest,ReadDeadlineTest,ReadRetryTest,MetaQuotaTest`
to check the shared read budget. A controlled monotonic clock advances at
fixture responses. The tests also interrupt a blocked owner check and exercise
real timeouts on the first attempt and retry. A rejected dispatch must leave
the last quota slot available.

Run `./mvnw -B --no-transfer-progress test -Dtest=ReadRetryBudgetTest,HttpReadBaseline`
to verify that 20 unavailable profile reads make 25 dispatches at the default
limit. Check the exact 60-second boundary, disabled retries, cooldown priority
and concurrent admission for the last retry. The five-session HTTP scenario
expects five retries and five skips for ten persistent 503 responses.

Run `./mvnw -B --no-transfer-progress test -Dtest=ReadCircuitTest,CircuitFailureTest,HttpTransportTest`
to check rolling outcomes, probe contention, stale responses, failure classification
and cross-session isolation. The optional HttpReadBaseline uses a 100% failure threshold
to keep its mixed workload comparable to R5. The dedicated HTTP circuit test uses 50%.

Run `./mvnw -B --no-transfer-progress clean test -Dtest=SingleFlightTest,HttpTransportTest#fiveSessionsShareOnlyTheVerifiedMainGet`
to check cancellation, credentials, group limits and five local HTTP sessions.
The fixture admits owner checks in sequence while the main GET stays blocked.
Expect five checks, one main GET and four joins. A separate burst holds four
owner checks at once. The fifth caller must be refused before joining.

Run the combined STDIO and HTTP checks with single flight enabled on local fixtures.

```sh
./mvnw -B --no-transfer-progress clean test \
  '-Dtest=StdioTest#combinedReadProtections+protocol,HttpTransportTest#combinedReadProtections+fiveSessionsShareOnlyTheVerifiedMainGet'
```

Expect five successes despite an initial 503, two `NOT_FOUND` results and one
`AGENT_LOOP_DETECTED`. After a profile request receives 429, the blocked post
lookup must report `RATE_LIMITED` with 60 seconds left on the fixture clock.
HTTP checks the exchange counts and one loop observation per shared failure.
The STDIO write fixture simulates a publish timeout and expects no second POST.

Run `./mvnw -B --no-transfer-progress test -Dtest=HttpReadLoad,HttpReadBaseline`
for the [six load configurations](api-resilience-load.md). Filter output by
`R9 ` for request counts, local refusals, peak exchanges, p50/p95 and mean bytes.
Timing is observational. Request counts, results and cleanup are assertions.

See the [quota and retry checks](v0.10.0-review.md) for request counts across
STDIO and Streamable HTTP. Compare both transports with the same
[read schemas](../../src/test/resources/read-schemas.json).

Expect three smoke passes.
Run `node --test scripts/test_tunnel_settings.mjs` for five additional tests and
`node examples/openai-tunnel.mjs --check` for the [local HTTP check](../en/openai-tunnel.md).
The latter requires tunnel-client and JAVA_HOME. Neither command needs a real token.
Inspect the fresh XML reports in `target/surefire-reports/` for failures, errors
and skips. The launcher tests require POSIX. A successful build alone does not
exercise the packaged STDIO server in all three modes.

| Layer | What it checks |
|---|---|
| [ManagedTokenProviderTest](../../src/test/java/ru/letenkov/threadsmcp/client/ManagedTokenProviderTest.java) | Bootstrap, owner checks, error 190, fresh store, restart and manual rollback |
| [ReadKeysTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/ReadKeysTest.java) | Read tool allowlist, effective defaults, recursive key ordering, array order and owner context boundaries |
| [ReadLoopGuardTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/ReadLoopGuardTest.java) | Sliding window, exact expiry, settings, resets, eviction at capacity, restart, concurrent rejections and late responses |
| [HttpTransportTest](../../src/test/java/ru/letenkov/threadsmcp/config/HttpTransportTest.java) | JWT isolation, session lifetime, stable keys across JWT changes and reconnects, three fresh sessions for one owner, token renewal, loop protection on all eight tools, error and log redaction, retry counts, zero requests during a block and shared cooldown priority |
| [ThreadsApiClientTest](../../src/test/java/ru/letenkov/threadsmcp/client/ThreadsApiClientTest.java) | URLs, headers, validation, paging, missing metrics and safe error mapping |
| [InsightsMapperTest](../../src/test/java/ru/letenkov/threadsmcp/client/InsightsMapperTest.java) | Missing and zero counts in series, audience groups and repeated links, invalid numeric types and overflow |
| [PublishingServiceTest](../../src/test/java/ru/letenkov/threadsmcp/service/PublishingServiceTest.java) | Write gate, text, target, request order, readiness, failures and absence of duplicate POSTs |
| [StdioTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/StdioTest.java) | Child JVM, schema validation, nine or eleven tools and responses through a [mock upstream](../../src/test/java/fixture/FixtureServer.java) |
| [BootstrapToolsTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/BootstrapToolsTest.java) | Diagnostic ping |
| [Python tests](../../scripts) | Synthetic private files and environment, version mismatch, process exit, timeout and trailing stdout |
| [JAR smoke test](../../scripts/smoke_stdio.py) | Empty credentials, server and manifest versions, exact catalogs of 9, 10 and 11 tools, calls and clean exit |

### Isolated app credential snapshot

Run `./mvnw -B --no-transfer-progress test -Dtest=AppAccessTokenTest,FileTokenStoreTest`
on macOS or Linux. The [snapshot tests](../../src/test/java/ru/letenkov/threadsmcp/token/AppAccessTokenTest.java)
use temporary files and synthetic values. They check access before path inspection,
file separation, permissions, byte limits, line endings, rotation and diagnostics.
They also replace files and directories between validation and use, change
permissions after opening and check descriptor-relative link rejection.
Linux requires a mounted procfs with access to the process’s own descriptors.
See the [stage log](app-token-plan.md) for the remaining filesystem and transport
constraints. No server setting enables this reader.

### Trending Topics adapter (fixtures only)

Run `./mvnw -B --no-transfer-progress test -Dtest=TrendingHttpExchangeTest,TrendingTopicsClientTest,TrendingTopicsIsolationTest,MetaQuotaTest,ReadConcurrencyTest,AppAccessTokenTest,ArchitectureTest`.
The [transport tests](../../src/test/java/ru/letenkov/threadsmcp/client/TrendingHttpExchangeTest.java)
pass HTTP/1.1 bytes through HttpCore using a simulated TLS socket. They check
the request target, TLS setup before credential use, timeout and redirect
handling, the 2 MiB response limit and the distinction between permission
denial and quota exhaustion. They never connect to Meta. ArchitectureTest
restricts calls to the app credential header method to TrendingHttpExchange.
The [adapter suite](../../src/test/java/ru/letenkov/threadsmcp/client/TrendingTopicsClientTest.java)
checks the fixed list route for five countries, synthetic app credential identity,
response validation, single-attempt failures, concurrent quota admission and
cooldown isolation. The owner check uses a callback and the exchange is a fake.

On macOS and Linux, the [isolation suite](../../src/test/java/ru/letenkov/threadsmcp/client/TrendingTopicsIsolationTest.java)
uses a temporary user store, the profile client and two simulated transports.
It checks credential separation, the user snapshot and file after app errors,
the serialized problem, and request counts before and after cooldown.
Profile verification and the list request share a deadline.
The tests cannot establish real Meta access or client eligibility. See the
[stage log](app-token-plan.md) for what remains before enabling the tool.

### Trending Topics test catalog

Run `./mvnw -B --no-transfer-progress test -Dtest=LocalTrendingTest,DesktopImportTest,TrendingCatalogTest,ReadKeysTest,ReadLoopGuardTest`.
The [catalog suite](../../src/test/java/ru/letenkov/threadsmcp/mcp/TrendingCatalogTest.java)
uses in-memory STDIO for discovery, a successful read and invalid input.
It also calls the same handler directly to check the five countries, JSON parity,
safe errors, shared quota, cooldown and loop protection. The owner and app reads
are synthetic. See the [integration log](trending-integration-plan.md) for limits.

The Desktop ZIP also checks all 14 tools together using discovery only.
The JAR and standard Desktop ZIP smoke tests also start an opted-in local process
with a temporary private app token file. They check the five country codes and
reject a missing country before network access. The HTTP test sets the flag too
and still expects only eight reads. Never put real credentials into these tests.

### Disabled Trending Topics

For [#79](https://github.com/letenkov/threads-mcp-spring-ai/issues/79), verify the
standard distribution with synthetic credentials. Use the repository root.

```bash
./mvnw -B --no-transfer-progress clean package -Dtest=HttpTransportTest#disabledTrendingTopicsRejectsDirectCallsBeforeUpstreamReads
python3 -B scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
python3 -B scripts/package_plugins.py
python3 -E -B examples/experiments/desktop-preview/check_preview.py --standard target/desktop-import/*.zip --images
```

Each check verifies the catalog and calls `threads_get_trending_topics` with
`{"countryCode":"US"}`. Expect JSON-RPC `-32602` for an unknown tool, with no
result. An invalid argument or a token rejection would not prove the tool is
disabled. The authenticated loopback HTTP test also counts reads through the
mock Threads client and expects zero. STDIO and Desktop check the protocol
response only. The Desktop harness runs the packaged ZIP without a GUI.

The separate preview for #64 intentionally exposes the tool. Keep that preview
and historical JAR checks using `--read-only-version` outside this assertion.

### Exclusive v1 token store

On macOS or Linux, run both renewal settings with synthetic credentials.

```bash
./mvnw -B --no-transfer-progress -Dtest=StdioTest#exclusiveV1Store test
```

The first JVM reads a profile and keeps stdin open. A second JVM using the
same file must exit with a storage access error before replying to `initialize`.
The first JVM must still serve the profile. After EOF releases the lock, a
different account must fail the stored account check and the original account
must reopen the file. The fixture checks for exactly one renewal when enabled
and none when disabled. This test preserves the [v1 baseline](adr/003-token-writer-handoff-plan.md)
without contacting Meta or starting Desktop.

### Token store formats

Run the storage suite on macOS or Linux with a private temporary directory outside Git.

```bash
./mvnw -B --no-transfer-progress -Dtest=FileTokenStoreTest,RenewalStoreTest test
```

The [v1](../../src/test/resources/fixtures/store-v1.json) and
[v2](../../src/test/resources/fixtures/store-v2.json) examples contain synthetic
credentials. Managed mode defaults to v1. Shared STDIO requires v2. Each
reader rejects the other format. Keep operational token files outside Git.

The [v2 tests](../../src/test/java/ru/letenkov/threadsmcp/token/RenewalStoreTest.java)
exercise account and policy mismatches, private file checks, concurrent replacement,
stale writes and failures on either side of the atomic move. The fault injection
models an exception around the move. It does not simulate power loss.

### Local writer handoff

On macOS or Linux, run the storage and coordination tests together.

```bash
./mvnw -B --no-transfer-progress -Dtest=FileTokenStoreTest,RenewalStoreTest,RenewalCoordinatorTest test
```

[RenewalCoordinatorTest](../../src/test/java/ru/letenkov/threadsmcp/token/RenewalCoordinatorTest.java)
starts three JVMs with empty environments, a fixed clock and a synthetic v2
record in a private temporary directory. It uses `/bin/kill` to suspend and
resume its own child processes. The writer must keep its role through a pause
longer than the maximum polling interval. The test then closes two successive
writers and checks that the remaining processes take over without restarting.

The test provisions both lock files. A shared lock on `token.json.maintenance.lock`
blocks maintenance even when the last reader is paused and `token.json.lock` is
free. A missing lock file stops v2 startup. Never create or replace lock files
manually in an operational store. The tests exercise the coordinator directly.
They do not start a shared MCP session or call Meta.

### Shared token reads

Run the v2 provider tests alongside the current managed provider and API client.

```bash
./mvnw -B --no-transfer-progress -Dtest=SharedTokenProviderTest,ManagedTokenProviderTest,ThreadsApiClientTest test
```

[SharedTokenProviderTest](../../src/test/java/ru/letenkov/threadsmcp/token/SharedTokenProviderTest.java)
starts two reader JVMs against one synthetic store. The test JVM commits a new
generation. Both readers must return the new fixture profile without restarting.
Each reader checks the owner once per stable generation. Spring's mock HTTP
transport handles both owner and profile requests.

Other cases cover concurrent callers, replacement during verification, expiry,
revocation, unreadable files and delayed authorization errors. Up to three
verification attempts are allowed when generations change mid-check. The
provider never replays the profile request or falls back to bootstrap settings.
These tests exercise the internal provider directly. For Spring integration, see
[shared STDIO](#shared-stdio).

### Desktop token permissions

Use synthetic tokens and Spring's mock HTTP transport for the
[Desktop grant checks](threads-api.md#desktop-scope-verification).

```bash
./mvnw -B --no-transfer-progress -Dtest=TokenRequestTest,DesktopImportTest,SharedRenewalTest,DesktopPublishingTest,DesktopPostTest test
```

Check that the imported snapshot contains the verified grants and an existing
store stays byte-for-byte unchanged on read. A new token must lose any missing
grant, even after a timeout. Test an unexpected owner, expiry, malformed data,
conflicting fields, redirects and rate limits. Require zero publication requests
and no confirmation prompt for missing permissions. The packaged Desktop server
still returns `WRITE_DISABLED` even with the local tool flags enabled.

### Writer renewal recovery

```bash
./mvnw -B --no-transfer-progress -Dtest=TokenRequestTest,SharedRenewalTest,SharedTokenProviderTest,RenewalCoordinatorTest,TokenLifecycleServiceTest test
```

Run each class separately with `-Dtest=ClassName` as well as together.
[TestClock](../../src/test/java/ru/letenkov/threadsmcp/TestClock.java)
reads the current instant from the test that owns it. A zone change returns
a fixed snapshot. [RenewalFixture](../../src/test/java/ru/letenkov/threadsmcp/token/RenewalFixture.java)
copies the v2 fixture into a private directory for each test. The coordinator
tests create their own locks to check the order of migration. The provider
and renewal tests start with both locks in place.

[SharedRenewalTest](../../src/test/java/ru/letenkov/threadsmcp/token/SharedRenewalTest.java)
uses a controlled clock, synthetic credentials and request counters in Spring's
mock HTTP transport. It checks the stored intent before responding to a refresh.
The tests inject faults before and after the atomic move and advance time across
retry deadlines without waiting for real tokens to expire.

One test terminates its own writer JVM while the mock is holding the response.
The surviving reader must take over, detect the pending intent and block further
renewal without sending a second request. Another test starts a clean shutdown
before the response arrives and checks that the late candidate cannot be saved.
These are internal v2 tests. No real API call, token migration or shared MCP
session is involved.

### Token store maintenance

```bash
./mvnw -B --no-transfer-progress -Dtest=TokenMaintenanceTest,FileTokenStoreTest,RenewalStoreTest,RenewalCoordinatorTest test
```

[TokenMaintenanceTest](../../src/test/java/ru/letenkov/threadsmcp/token/TokenMaintenanceTest.java)
runs each command in a separate JVM with an empty inherited environment, a new
synthetic store and a mock owner endpoint. To run just these three checks, use
`-Dtest=TokenMaintenanceTest#isolatedCommand`.
There is no public maintenance launcher or MCP tool.

| Command | Required state | Result |
|---|---|---|
| `migrate` | Valid v1 with known issue or refresh time and future expiry | v2 generation 1 in `READY`, preserving token metadata |
| `rollback` | Unexpired v2 in `READY` | v1 with the current token, ignoring backups and bootstrap settings |
| `recover` | `PENDING`, `BLOCKED`, `REAUTHORIZE` or expired v2 | Next generation in `READY` with a different long-lived token for the same owner |

Only recovery accepts replacement credentials through the settings map.
The operator supplies UTC issue and expiry times. The issue time must be later
than the previous issue or refresh time and no later than the current time.
The owner endpoint verifies identity only. No command accepts a token argument
or clears a pending operation in place.

Both locks must be held exclusively during owner verification and replacement.
Tests also cover a running participant, incompatible readers, repeated commands
and failures on either side of the atomic move. `WRITE_UNCONFIRMED` means the
move may have completed. Inspect the current state before taking further action.
The command never retries the move or restores a backup.

### Shared STDIO

Run these checks on macOS or Linux using JDK 21.

```bash
./mvnw -B --no-transfer-progress '-Dtest=StdioTest#shared*,TokenLifecyclePropertiesTest' test
python3 -m unittest discover -s scripts -p 'test_run_local.py'
node --test scripts/test_tunnel_settings.mjs
```

The v0.19.0 server and local launcher accept `THREADS_TOKEN_SHARED_ENABLED=true`
(default `false`). Shared mode requires an existing private v2 file and both lock
files on a trusted local POSIX volume. Set management and auto-refresh to true.
The numeric owner, renewal threshold and check interval must match the store.
The server rejects manual credentials, short-token exchange, writes, diagnostic
ping and the HTTP profile. The tunnel launcher also rejects shared settings.
Startup never converts a v1 file. Use the synthetic setup for regression tests.
The released v0.3.0 server has no shared mode.

[StdioTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/StdioTest.java)
starts Spring in child JVMs with a mock upstream. The writer renews once, saves
generation 2 and reopens it after EOF. In the reader test the parent holds
the writer lock. The child lists nine read-only tools, reads a synthetic profile
and returns `NOT_AUTHORIZED` when the file becomes unreadable as a v2 record.
Rejected launches must leave stdout empty and the input file unchanged.
The HTTP rejection case activates the profile with web startup disabled.

### Shared STDIO handoff

On macOS or Linux, allow the test process to signal its own child JVMs.
The fixture uses a private temporary directory and synthetic credentials.

```bash
./mvnw -B --no-transfer-progress -Dtest=StdioHandoffTest test
```

[StdioHandoffTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/StdioHandoffTest.java)
starts three Spring applications with independent MCP streams and a common
v2 store. All three list nine read tools and read the synthetic profile before
and after a single renewal. Closing the first writer's stdin transfers the role
to a reader. Killing the second writer transfers it to the last live session.
The test never restarts either reader.

Separate two-process runs pause the writer for longer than the maximum
election interval, preserve a retry deadline after HTTP 429 and kill the
writer at five points. The clock-controlled [renewal tests](#writer-renewal-recovery)
also check the exact retry deadline.

| Interruption | State after takeover | Total refresh requests |
|---|---|---|
| Before saving intent | `READY`, generation 2 | 1 from the successor |
| After saving intent, before sending | `BLOCKED`, generation 1 | 0 |
| While the mock holds the response | `BLOCKED`, generation 1 | 1 |
| After owner verification, before replacing the file | `BLOCKED`, generation 1 | 1 |
| After replacing the file | `READY`, generation 2 | 1 |

[HandoffProbe](../../src/test/java/ru/letenkov/threadsmcp/token/HandoffProbe.java)
records a session label, role, operation and synthetic credential generation.
For four crash cases it inserts a barrier around the store's atomic move.
The real provider, election timer and renewal scheduler run in the child JVMs.
The mock handles upstream calls. Each case checks child termination, both
locks and the event log format. These tests run independently of Desktop.

### Desktop package verification

Use the [T9 report](../research/codex-desktop-shared-stdio.md) to check the
development JAR digest and exact archive contents. Extract the archive in an
isolated directory. Resolve `${PLUGIN_ROOT}` there and set both `HOME` and
`-Duser.home` to a new temporary directory outside Git. Clear inherited settings.
Use synthetic data only. Keep the fixture outside the renewal window.

Run the two-session protocol and lock checks in the report. Require empty
stdout on rejected startup and JSON-RPC only after initialization. For the
negative tool call, invalidate only the throwaway record before the request.
Never use an intact synthetic token for a live profile call. Desktop acceptance
requires separate authorization and evidence from the selected plugin.

### Other focused checks

For a focused check during development run

```bash
./mvnw -B --no-transfer-progress -Dtest=PublishingServiceTest,StdioTest test
```

Run the full verification again after focused tests. Keep HTTP mocks inside test
configuration and order expectations so unexpected requests fail the test.

## CI and release evidence

See the [v0.19.0 verification report](v0.19.0-review.md) for the JAR, ZIP,
client checks and coverage limits.

CI, release documentation checks and plugin packaging share the
[version rules](../../scripts/release_version.py). A stable release tag
must match the project version exactly, for example `v0.19.0` for `0.19.0`.
Local builds also accept a `-SNAPSHOT` suffix.

CI runs on pull requests, pushes to `main`, tags, manual dispatch and
published stable releases. Pushes to other branches use the pull request
run. A new revision cancels the previous run for that PR. To test a branch
without a PR after the workflow is on main, use **Run workflow**.

Every eligible run checks release documentation and tracked environment
filenames. A push of a stable version tag (`vX.Y.Z`) checks that the tag matches
the POM and release documentation at that commit, then stops. It skips the
Python and Node.js test suites, the Java jobs and all uploads. This also applies
to a tag pushed without a release. To run full verification on that tag without
publishing, use **Run workflow**.

All other eligible runs include the Python and Node.js suites.
For PRs and main pushes, [scope detection](../../scripts/ci_scope.py)
compares both trees, including deleted paths and both sides of renames.
Changes confined to Markdown under `docs/`, the listed root documents,
`website/` and `.github/workflows/website.yml` can skip Java.
The site workflow checks the static build and Chromium independently on changes
to the site or its content sources. Only the main branch can deploy to Pages.
Plugin skills, mixed changes, empty diffs and missing bases require full CI.
Other tag pushes (including `vX.Y.Z-rc.1`), manual dispatch and stable
`release.published` events use full CI. Drafts and prereleases do not trigger
release builds. An independent push of a prerelease tag still follows the
tag rules. Only a published stable release can upload files.

Three Java 21 jobs run concurrently. Two run `StdioTest` and
`StdioHandoffTest` in isolation. The packaging job runs `clean verify`
with just those classes excluded. Keep the matrix and exclusions in sync.
The same job runs `ArchitectureTest` during the test phase and both
Spotless and Checkstyle during `verify`. Run `./mvnw -Dtest=ArchitectureTest verify`
for a focused local check. See the [Java style guide](java-code-style.md)
for formatting commands and the scope of the checks.
The first build runs with `TZ=UTC`. The second runs with `TZ=Europe/Moscow`
and uses `-DskipTests clean package` in a separate directory.
Both builds must produce byte-identical JARs, ZIPs and SHA-256 files.
The comparison includes all archive metadata.
The packaging job also tests the packaged JAR over STDIO. Publishing
requires successful packaging and both isolated suites.

CI checks the manifests
against the [Agent Plugins 1.0.0 schemas](../../scripts/schemas/1.0.0/) and parses
the skill metadata. Each schema's `$id` identifies its source. These checks
cannot detect every secret. See [reproducible packaging](building.md#verify-reproducible-packaging).

### MCP catalog contract

[ToolCatalog](../../src/test/java/ru/letenkov/threadsmcp/ToolCatalog.java) checks
the actual text-only STDIO and HTTP listings, including managed sessions and
reconnection. The [Python smoke client](../../scripts/smoke_stdio.py) shares
its catalog check with the [Desktop ZIP test](../../examples/experiments/desktop-preview/check_preview.py).
Both expect one complete page, exact names without duplicates, matching titles,
closed argument schemas and four boolean hints per tool. Check the
[expected values](security-compliance.md#s2--аннотации-инструментов-для-v061)
before changing the catalog. Only the ZIP scenarios exercise image modes in the catalog checks.

The [CI workflow](../../.github/workflows/ci.yml) runs the Desktop check
once against the already verified ZIP, after the JAR smoke test and before
release asset transfer. The check uses synthetic credentials and does not
require repository secrets. Keep Python assertions enabled. Reproduce the
step from the repository root with exactly one verified archive.

```bash
python3 -E -B examples/experiments/desktop-preview/check_preview.py --standard target/desktop-import/*.zip --images
```

The Python suite changes each hint in synthetic listings and checks that
missing fields, inverted values, integers and strings fail. Package tests
also alter publisher metadata and recompute the checksum to verify that
the content check still rejects the archive.

### Release documentation gate

Before tagging, compare the [ADR register](adr/README.md) with the numbered
decisions in that directory. Count each decision once, excluding companion
plans. For changed behavior, verify the status, implementation links and test
evidence against the release commit. Update the affected decisions and
[architecture diagrams](architecture.md), preserving historical context.
Record any superseded scope and unresolved checks in the release review.

The documentation check requires nonempty English and Russian privacy
policies, SECURITY.md and LICENSE even without a tag. Both root READMEs
must link to the corresponding policy, security instructions and license.
The documentation index must link to both policies.

The same check compares both root README tables with [the public tool list](../../scripts/public_tools.txt)
from the checked revision. Each tool must appear once in the middle column of a
three-column table headed `Tool` or `Инструмент`, with a task, access conditions
and a link to the matching localized section. Prose and code samples do not count.
Run `python3 -B scripts/check_release_docs.py` for Markdown changes. No Java is required.

When adding or removing a public tool, update the list, both tables and the
transport fixtures together. A change to the list triggers the full build.
The HTTP test saves names from an authenticated local session. The STDIO and
Desktop checks collect names across configurations, excluding the diagnostic
ping run. The final check requires all three reports and compares their union
with the same list. To reproduce it after a clean Maven verify, run

```sh
python3 -B scripts/package_plugins.py
python3 -B scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar --catalog-out target/stdio-tools.txt
python3 -E -B examples/experiments/desktop-preview/check_preview.py --standard target/desktop-import/*.zip --images --catalog-out target/desktop-tools.txt
python3 -B scripts/check_release_docs.py --catalog-dir target
```

Review the complete current documentation in both languages before tagging.
Check defaults, permissions, tool names, CLI examples, recovery, platform
support and test results against the actual candidate. Keep older release
records intact. Put the candidate version, dated changelog entry, final
release notes and known verification limits in the release PR. Do not claim
that uploads or live tests have succeeded before they run.

Run these commands from the repository root with the intended tag.

```bash
python3 -B scripts/check_release_docs.py --tag vX.Y.Z
python3 -B -m unittest discover -s scripts -p 'test_*.py'
```

The offline check scans tracked Markdown
for local inline links and anchors. It checks release markers and download
paths on current pages against the POM. Development snapshots use the latest
dated changelog version for downloads and cannot be tagged as stable.
Review newly added files after staging. This check cannot judge prose, verify
remote URLs or replace the manual review. CI checks the event commit on
push, pull requests and stable releases before building or uploading assets.

After merge, use a clean checkout of the reviewed main commit. With GitHub CLI
authenticated, preview the exact release body and commit before approval.

```bash
python3 -B scripts/create_release.py vX.Y.Z --title "Short release title"
```

The release command reads committed files,
requires successful push CI for the exact main SHA and rejects existing tags.
Only after owner approval repeat that command with `--publish`. Stop on any
failure. If the commit changes, repeat review and approval. The command pins
the target SHA and uses the committed notes with repository links resolved.
The GitHub release event occurs after publication. CI can block asset uploads
but cannot prevent tags created outside this procedure. Never move a published
tag to fix documentation. Correct main and update the public notes if needed.

### Release assets

A [published release event](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#release)
for a stable version runs verification again at the event commit. The tag must
match `vX.Y.Z` and the project version. Only the dependent publication job has
`contents: write`. It downloads the artifact by ID from that same run, checks
the release ID and tag commit, and compares existing files before uploading
anything. A stable tag push and publication can appear as two workflow runs
for the same commit. Only the release run builds the assets. The two clean
builds inside that run remain mandatory for the reproducibility check.

The job downloads all four [release assets](https://docs.github.com/en/rest/releases/assets)
after upload and verifies the bytes and both checksums. If interrupted, rerun
the workflow for the same published release. A conflict requires inspection.
The job never deletes or replaces an asset. For a local simulation, run
`python3 -m unittest discover -s scripts -p 'test_release_assets.py'`.
This uses fixtures and requires neither GitHub credentials nor a test release.

### HTTP image publication

In the upstream repository, `http-image` waits for successful `verify`,
`stdio` and `publish` jobs on a published stable release. It checks the
release tag against the event ref and compares the build JAR with the
published JAR before pushing the multi-platform image. A failed asset
upload blocks image publication. A failed image job leaves existing
release assets intact.

Manual publication on `main` still requires `publish_http_image` and a
successful build. The release asset job is skipped for this path.
See the [GHCR runbook](../../deploy/http/README.md#ghcr) for recovery.
Run `actionlint .github/workflows/ci.yml` and
`python3 -B -m unittest discover -s scripts -p 'test_http_image.py'` locally.
The offline tests do not publish an image.

### M8ven release report

After the four assets pass verification, a separate read-only job in the
upstream repository writes an advisory [M8ven report](../../scripts/m8ven_report.py)
to the GitHub Actions run summary. It sends the public repository URL and
full release SHA to the [score endpoint](https://m8ven.ai/docs/mcp-api)
once without credentials. Other events never request a live rating.

The report compares the current trust grade with the fixed v0.6.1 baseline
(B, commit `2396b43`). Compare summaries across releases for other changes.
An anonymous lookup cannot queue a scan. If the index lags, follow the commit
link in the summary later. A stale or unavailable reading produces no grade.
Neither service failures nor grade changes block publication. Java coverage
is partial and the public result does not include publisher findings.

Live checks are separate. With explicit operator approval, [inspect the profile](../en/mcp-inspector.md)
and compare the selected account and post with Threads. Never publish Threads posts as part of CI.
A manual write requires separate approval for the exact text and target. Record
what was actually verified and any untested platforms without exposing user data.

## Analytics across clients

The [analytics contract](advanced-analytics.md) uses the same eight read tools
in STDIO and authenticated HTTP. Both tests compare the text JSON with
`structuredContent`, including daily views, zero clicks, demographic groups
and separate share and repost counts. Run the transport checks with
`./mvnw -B --no-transfer-progress -Dtest=StdioTest#protocol,HttpTransportTest test`.
HTTP uses a loopback server and fixture credentials.

The standard Desktop ZIP check below verifies the optional `breakdown`
argument and local rejection of three invalid requests. It does not confirm
the installed Desktop version, a live account or access to demographics.
For a separate manual check see the [client checklist](v0.8.0-plan.md#desktop-checks).

## Private desktop package

For the current local build, run
`python3 -B examples/experiments/desktop-preview/check_preview.py --standard target/desktop-import/threads-mcp-0.19.0.zip`
after packaging. The check uses synthetic credentials and verifies 8, 9 and
10 tools. Without form support both write tools must return `FORM_UNAVAILABLE`.


Run `./mvnw -Dtest=DesktopImportTest,SharedRenewalTest,RenewalStoreTest test`
for isolated import, storage and renewal checks. Use synthetic values only.
The test transport checks the fixed Meta owner endpoint and authorization
header. The scheduler test advances a controlled clock across a restart
and verifies the first refresh and transition to the regular schedule.

After clean verification in a disposable checkout, run
`python3 scripts/package_plugins.py` from its root. Keep the verified JAR as
the reference. Maven Clean removes local archives. To repeat the checks
offline, run the following commands from the same checkout.

```sh
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/package_plugins.py --verify target/desktop-import/threads-mcp-*.zip
```

Keep one ZIP in the directory. For a stable release, pass `--tag "$GITHUB_REF_NAME"`
to both packaging and verification. The tag must match the project version
in `pom.xml`. Verification compares the five entries with the local templates
and JAR, then checks the digest and filename in the adjacent `.zip.sha256`.
Use an independently built JAR from the same source revision. The private
resource checks cover known paths and patterns, and do not audit third-party
dependency contents. To repeat CI's [manifest and skill checks](../../scripts/check_manifest.py)
locally, install `jsonschema==4.25.1` and `PyYAML==6.0.3` in a temporary virtual
environment and run `python3 scripts/check_manifest.py target/desktop-import/*.zip`.

See [first launch](../en/plugin-installation.md) before enabling the plugin.
Use a separate OS account when testing a fresh install. Native Windows
storage is unsupported. Do not mix builds while the initial generation
has an `importedAt` field and unknown expiry.

## Offline image snapshots

Run `./mvnw -B --no-transfer-progress -Dtest=LocalImageTest test` with Java 21
on macOS or Linux. The tests create private temporary directories, synthetic
images, links and a FIFO using the system mkfifo utility. They need no account
or media folder. Record the filesystem type and the Java directory stream
support with the [snapshot test results](v0.6.0-plan.md). Running on OverlayFS does not
establish behavior on ext4 or network mounts.

For macOS, run `./mvnw -B --no-transfer-progress -Dtest=LocalImageTest,DarwinImageTest test`
on APFS. The five Darwin tests exercise descriptor-relative reads while
moving temporary folders, replacing files, inserting links and changing permissions.
A skipped Darwin test on Linux does not count as a macOS result.

## Desktop image tools

Run `python3 -B examples/experiments/desktop-preview/check_preview.py --standard target/desktop-import/threads-mcp-0.19.0.zip --images` on a local package built with `scripts/package_plugins.py`. Only simulation grants all three consents. Live fixtures reject each action before network access. The test launches isolated Java processes with synthetic stores and the violet and mint sample. It checks registration, schemas, refusal, cancellation, each negative choice, replay, revocation during both forms and unchanged legacy file contents. Desktop rendering and live Page authorization require separate checks.

## Offline image publication checks

Run `./mvnw -o -B --no-transfer-progress -Dtest=ImagePublisherTest,ImagePublicationTest,ImageComparisonTest,LocalImageTest test`
after populating the Maven cache. ImagePublisherTest checks account and token
mismatches before journal reservation, a replaced token generation, duplicate
simulation attempts and removal of the synthetic post ID from the result.
The transport tests use sentinels to check
request bodies, credential separation, object ownership, status polling and
cleanup after failures. The interruption test stops the wait after the first
`IN_PROGRESS` response. It checks that the interrupt flag remains set, no
publication or deletion follows and the operation cannot be reused.
LocalImageTest checks revocation during read consent and ensures a failed
confirmation consumes the draft without starting a simulation.
ImageComparisonTest generates PNG and JPEG images in memory. A one-channel
change in the final partial PNG tile must fail. On a black JPEG fixture the
mean error boundary is 5 versus 6 and the single-channel boundary is 96
versus 97. The tests also recompress the [Desktop sample](../../examples/experiments/image-preview/src/main/resources/A/same.png)
at eight JPEG quality settings from 60 to 100. Negative cases cover local color
shifts, alternating brightness, an isolated bright mark, excessive color error
and a partial edge tile. Synthetic progressive JPEGs exercise complete and
truncated scans, malformed selectors, metadata size and duplication, changed text
and rejection of progressive files as local input. A small bitmap font makes the text substitution independent
of the installed fonts. The packaged STDIO test above checks both caption modes
and validates the simulation summary, including the second download.
[Manual test report](image-simulation-review.md)

The test fixture `src/test/resources/fixtures/urgb.icc` contains only the 456-byte
uRGB profile marked CC0 in the Facebook photo experiment. Tests insert it into
a generated JPEG and check the local rejection, remote match, altered pixels,
wrong dimensions, unknown profile, changed segment numbering, truncation,
duplicate segments and trailing data. ImagePublicationTest checks that a rejected
source never reaches container creation and keeps its reason after cleanup.

## Image tool responses

Run `./mvnw -o -B --no-transfer-progress -Dtest=ImageToolResultsTest test`
to compare text and structured JSON for four live outcomes and two simulation
outcomes. These fixtures check error flags, optional fields and recovery commands
without making network requests.

## Image simulation recovery

Run `./mvnw -o -B --no-transfer-progress -Dtest=PublishJournalTest,ImageJournalTest,ImageCrashTest,RenewalCoordinatorTest test`
to check journal contention, interrupted writes and token writer handoff.
Both journal suites remove the lock from a synthetic journal and verify that
the next attempt returns `PUBLISH_STATE_UNAVAILABLE` without recreating the
lock, modifying the data or entering the callback.

Run `./mvnw -o -B --no-transfer-progress -Dtest=ImageCrashTest,ImageJournalTest,ImageRepeatTest,ImagePublicationTest test`.
The crash tests start child JVMs with synthetic data and stop each child immediately before or after a fixture mutation. A second JVM tries the same submission with a different Page. Tests also inject a failed atomic replacement, malformed and oversized files, changed permissions, and a clock at the 24-hour boundary. No disk is filled. The ZIP check above rotates a synthetic credential during the form and inspects the journal after process exit. See [manual recovery](../en/images.md#interrupted-simulations).

## Owner commands and token provider selection

Run `./mvnw -o -B --no-transfer-progress -Dtest=OwnerCommandsTest,TokenLifecyclePropertiesTest test`.
The command tests launch child JVMs with a temporary home, no credentials,
no interactive console and a deliberately invalid Spring web application type.
They check exit codes, diagnostics on stderr and empty stdout. In these cases
the image connection check exits with 2. Inspection and reconciliation can
report an error and exit with 0. Check stderr before assuming success.
The configuration tests reject conflicting shared STDIO settings before opening storage.

## Live image adapter checks

LiveImageExchangeTest uses in-memory streams and dummy credentials to exercise
HTTP framing, audience isolation, guard revocation and response limits.
The ZIP check uses synthetic live settings and denies each consent in turn.
It must never accept all three choices in live mode or create a live journal.
ZIP tests require the same image tool names in simulation and live mode, with
11 tools without replies and 12 with replies. Check titles and all four hints.
The default catalog has eight read tools. The owner CLI runs outside MCP.

Run `./mvnw -o -B --no-transfer-progress -Dtest=ImageConnectionCheckTest,ImagePublicationTest,DesktopImportTest,LiveImageExchangeTest test`.
ImageConnectionCheckTest verifies GET order, early termination, revocation
between requests and missing HTTP status. DesktopImportTest checks consent,
exit codes and safe CLI output. ImagePublicationTest compares numeric Graph
errors and redaction across both paths. It changes each identity after a
successful check and requires zero uploads.
A live post requires separate owner approval. Verify the Page, source, post,
cleanup and recheck, then check availability again after 24–48 hours.
