# Changelog

## Unreleased

## 0.19.0 — 2027-01-02

### Added

- Configure the single-replica HTTP deployment with a [Helm chart](docs/en/kubernetes.md#helm) available from GHCR without login. Set the host, resource budgets and existing Secret names in values (#230).

### Tests

- Verify a downloaded Helm archive against a trusted SHA-256 and local manifests before testing a clean installation in Minikube.
- Run [Helm checks](deploy/helm/check.py) in full CI builds. Reject invalid settings and differences from the kubectl baseline.
- Exercise the [local Helm package](deploy/kubernetes/lab/verify_helm.py) in a disposable Minikube namespace with synthetic API responses, metrics key rotation, rollback and alert recovery (#230).

## 0.18.0 — 2027-01-02

### Added

- Add a [single-replica Kubernetes deployment](docs/en/kubernetes.md) with a pinned v0.17.1 HTTP image, TLS proxy and local health probes (#83).

### Tests

- Exercise JWT authorization, synthetic profile reads, metrics key rotation, Grafana and rollback in an isolated Minikube lab.

### Documentation

- Record the decision for a [Minikube deployment](docs/development/adr/017-kubernetes-deployment.md) with local probes and protected metrics collection.
- Split the [roadmap](docs/ROADMAP.md) into Kubernetes Deployment (v0.18.0) and Helm Chart (v0.19.0). Move Load Testing to v0.20.0 and Production Readiness to v0.21.0.
- Explain [Desktop publishing concurrency](docs/en/publishing.md#one-publication-at-a-time) and how to handle `PUBLISH_BUSY` (#233).

## 0.17.1 — 2027-01-02

### Fixed

- [#227](https://github.com/letenkov/threads-mcp-spring-ai/issues/227) Return `TEXT_TOO_LONG` with the full weighted length, limit and excess for oversized posts, replies and image captions within the input safety bound.
- [#228](https://github.com/letenkov/threads-mcp-spring-ai/issues/228) Explain path, encoding and size failures during image preview without exposing file details. Keep `IMAGE_UNAVAILABLE` and disable retries.

## 0.17.0 — 2027-01-02

### Added

- Provision an [18-panel Grafana dashboard and three Prometheus alerts](deploy/monitoring/README.md) with fixture tests for failures, recovery, idle and missing data.

- Describe exported metrics in English. Include process CPU usage, committed virtual memory, JVM memory, uptime, platform threads, GC totals and known managed token lifetime in the protected HTTP snapshot.

- Add optional Prometheus export for loopback Streamable HTTP with a separate collector credential. Track MCP HTTP requests and upstream read outcomes separately from tool results (#219).

### Changed

- Document the [isolated Prometheus MCP and Grafana MCP lab](examples/experiments/metrics-mcp/README.md) and its read-only counter check.

- Accept [ADR 016](docs/development/adr/016-http-metrics.md) for HTTP metrics, collector access and rollback (#218).
- Document the [v0.17.0 monitoring plan](docs/development/v0.17.0-plan.md), existing Micrometer coverage and acceptance checks for Java and Docker (#194).
- Split the roadmap into [v0.19.0 Load Testing](docs/development/v0.19.0-plan.md) and [v0.20.0 Production Readiness](docs/development/v0.20.0-plan.md) (#81, #216).

## 0.16.0 — 2027-01-02

### Added

- Verify two concurrent STDIO profiles in the packaged JAR, including separate tool lists, lock release, failed startup and restart without credential fallback (#205).

- Manage local profiles with Java commands `profile create`, `list`, `update` and `delete` before Spring starts. Deletion requires the exact profile name (#204).
- Add per-profile JVM locks for shared reads and exclusive changes. A stable lock outside each profile protects manual and managed profiles independently of token storage (#203).
- Add an internal Java reader for existing local profile settings with strict JSON and POSIX file checks. Java and Python share 22 configuration fixtures (#202).

### Changed

- The Python profile launcher checks the JAR manifest and archive integrity before passing credentials to Java. Rebuild the JAR and update the launcher together (#201).
- Local STDIO now selects `default` when no profile is specified. First launch creates a private manual template and stops for setup. Use `--profile NAME` for another account or Python `--env-file` for the previous project file. No credential fallback (#167).

- Accept [ADR 015](docs/development/adr/015-local-profile-management.md) for Java CLI profile management and Python launcher compatibility (#167, #201).

- Plan a [k6 comparison](docs/development/v0.19.0-plan.md) of standalone Java, Docker and Kubernetes under load and during simulated outages (#81, #197–200).
- Update the [roadmap](docs/ROADMAP.md) to plan Java CLI profile management for v0.16.0 (#167), monitoring for v0.17.0, Kubernetes and Helm for v0.18.0 and production readiness tests for v0.19.0 before the stable v1.0.0 contract.

### Fixed

- Desktop now reports `PUBLISH_REJECTED` for otherwise unexplained HTTP 400 responses at the final publish step. It preserves the numeric Meta code and subcode when available. Local input errors still return `INVALID_ARGUMENT` (#210).

## 0.15.0 — 2026-12-31

### Added

- Check HTTP responses, logs, token diagnostics and meter metadata for synthetic credentials and session IDs (#186).
- Test Desktop account isolation across concurrent confirmation forms and a restart using synthetic credentials (#185).
- Test concurrent token renewal at the Retry-After boundary and record [offline lifecycle checks](docs/development/v0.15.0-plan.md) (#184).

### Changed

- Update Jackson to 3.1.10 (core, databind and YAML), Logback to 1.6.10 (classic and core), ANTLR runtime to 4.13.2, Swagger Jakarta annotations to 2.2.56 and JSON Schema Validator to 3.0.9. The validator brings itu 1.17.0. See the [runtime comparison and compatibility checks](docs/development/v0.15.0-inventory.md) (#183).
- Document the [v0.15.0 security review plan](docs/development/v0.15.0-plan.md) and inventory the v0.14.0 runtime artifacts (#80).

## 0.14.0 — 2026-12-30

### Added

- Read your own replies across discussions with [threads_get_my_replies](docs/en/tools.md#threads_get_my_replies) in STDIO and Desktop without a parent post ID (#172). HTTP keeps eight reads.

### Changed

- Document the [outgoing replies contract and verification plan](docs/research/outgoing-replies.md) (#169).
- Record [five Desktop checks](docs/development/v0.14.0-review.md#client-checks) on a real account covering pagination, parent lookups and invalid cursor handling (#172).

## 0.13.0 — 2026-12-30

### Added

- Add [experimental country trends](docs/en/tools.md#threads_get_trending_topics) to local STDIO and Desktop (#64). Explicit opt-in and a private App Access Token file are required. HTTP keeps its eight reads. Review [data restrictions](docs/en/configuration.md#trending-topics) before enabling.
- Explain the limits of `TOP` search in the [English](docs/en/tools.md#threads_search_posts) and [Russian](docs/ru/tools.md#threads_search_posts) guides. Document Meta’s data restrictions and the risks of using experimental Trending Topics builds (#79).
- Document [Meta API findings](docs/research/meta-api-access.md) on Trending Topics eligibility, keyword search permissions and a proposed outgoing replies feed (#64, #155, #169).
- Add an isolated [HTTPS transport for Trending Topics](docs/development/testing.md#trending-topics-adapter-fixtures-only) with a fixed destination, a bounded response and one GET per attempt (#64).
- Document the [Java CLI plan for local profiles](docs/development/java-profile-cli.md), including compatibility with the Python launcher and safe deletion (#167).
- Launch separate local STDIO accounts with [named profiles](docs/en/configuration.md#named-local-profiles), private JSON settings and isolated user credentials. Running without arguments keeps the project `.env` behavior (#164).
- Exercise Trending Topics in a [synthetic MCP catalog](docs/development/testing.md#trending-topics-test-catalog) with synthetic responses. Preserve loop detection when stripping app diagnostics. Default catalogs remain unchanged (#79).
- Check that the standard STDIO, Desktop and authenticated HTTP servers reject direct calls to the disabled Trending Topics tool. The [HTTP test](docs/development/testing.md#disabled-trending-topics) also checks for unexpected upstream reads (#79).
- Test Trending Topics isolation against a managed user token and a simulated profile endpoint (#64). Cover app rejection, cooldown, owner mismatch, missing or expired user credentials and shared quota exhaustion.
- Add a [fixture-only Trending Topics adapter](docs/development/app-token-plan.md) with a shared request budget, separate app cooldown and no automatic retries (#64).
- Add an [isolated app token file reader](docs/development/app-token-plan.md) for #64 with descriptor checks on macOS and Linux and synthetic tests.
- Link to [Boosty](https://boosty.to/letenkov) from both READMEs and the author section on both homepages. Configure the same URL for GitHub’s Sponsor button ([#143](https://github.com/letenkov/threads-mcp-spring-ai/issues/143)).
- Add GitHub Discussions to the Project menu and link the [welcome discussion](https://github.com/letenkov/threads-mcp-spring-ai/discussions/148) from both READMEs and the website footer.
- Link the “Why use MCP?” article and its English summary to the Russian publications on Medium, Habr and vc.ru.
- Propose [separate App Access Token handling](docs/development/adr/014-app-access-token.md) and [fixture checks](docs/development/app-token-plan.md) for Trending Topics ([#78](https://github.com/letenkov/threads-mcp-spring-ai/issues/78)). No runtime settings changed.
- Document [client restrictions for Trending Topics](docs/development/adr/013-trending-data.md) and proposed checks with synthetic data ([#77](https://github.com/letenkov/threads-mcp-spring-ai/issues/77)). Verified that all three tested v0.12.0 STDIO configurations omit the tool and reject direct calls. Permission to share real trends with MCP clients remains unresolved.
- Build and test the documentation for both the GitHub Pages project path and the optional threadsmcp.ru domain.
- Document how [release tracking](docs/development/release-tracking.md) connects milestones, issues, pull requests and verified releases.

### Changed

- Select a dedicated App Access Token for the Trending Topics list in [ADR 014](docs/development/adr/014-app-access-token.md). Verify [local HTTP header delivery](docs/research/trending-topics.md#локальная-передача-заголовка) with a synthetic token. [Direct API checks](docs/research/trending-topics.md#проверка-app-access-token-на-api-meta) confirmed Bearer for all five countries. The MCP tool defaults to disabled (#64).
- Record the dev/tester result and [review token selection](docs/development/adr/014-app-access-token.md) for Trending Topics (#64). Track [named local profiles](https://github.com/letenkov/threads-mcp-spring-ai/issues/164) in the backlog.
- Explain why keyword search covers only the connected account before Meta approves the app’s search permission. [HTTP MCP tests](docs/cases/2026-12-29-keyword-search.md) cover mixed authors, cursor encoding and an empty second page (#155). Search behavior is unchanged.
- Record the [external US test of Trending Topics](docs/research/trending-topics.md#внешняя-проверка-v0130) for #64 and #79. The reporter retrieved topics with a personal token in the standalone STDIO preview. This preview did not test the current app credential flow.
- Match the spacing above and below the previous and next links on documentation pages.
- Track open issues, Project status and milestones in the bilingual roadmap, including the first GitHub Discussion.
- Link the public GitHub Project views from the roadmap and mark Boosty support (#143) and App Access Token design (#78) complete.
- Split the [roadmap](docs/ROADMAP.md) into v0.13.0 Trending Topics Foundations, v0.14.0 Outgoing Replies, v0.15.0 Security Hardening, v0.16.0 Production Readiness and v1.0.0 Stable MCP API. The [v0.13.0 plan](docs/development/v0.13.0-plan.md) covers local activation (#64), fixture tests and bilingual guides (#79).

## 0.12.0 — 2026-12-29

### Added

- Optionally share an in-flight main GET across equivalent MCP reads after each caller verifies ownership. Keep one retry and one failure observation per shared read. Sharing is off by default and completed results are never cached.
- Pause an individual MCP read tool after repeated upstream failures. By default, at least 10 outcomes and a failure rate of 50% in the last 20 eligible outcomes trigger a 30-second pause. Return `CIRCUIT_OPEN` before owner verification and allow one recovery probe without a retry.
- Share five automatic read retries per rolling minute across MCP sessions by default. Set `THREADS_MAX_RETRIES_PER_MINUTE` to zero to disable them. When only the retry budget runs out, the caller receives the original upstream error.
- Limit concurrent outbound MCP reads to four per server by default. Set `THREADS_MAX_CONCURRENT_READS` to a positive integer. Saturated reads return `CONCURRENCY_LIMIT_EXCEEDED` without queuing or charging the rejected exchange.
- Count MCP reads, upstream dispatches by phase and local rejections with an optional Micrometer registry. Track read duration and active exchanges without exporting request data or opening a port.

### Changed

- Apply one `THREADS_READ_TIMEOUT` budget to the optional owner check, first GET and eligible retry for each MCP read. Stop waiting at expiry and reject late results with `UPSTREAM_TIMEOUT`. Publishing and token operations keep their existing timeouts.

### Tests

- Record two successful read-only calls through Threads MCP Remote in the [staging log](docs/development/api-resilience-plan.md).
- Compare six [HTTP read load scenarios](docs/development/api-resilience-load.md) on local fixtures and report shared requests separately from local rejections.
- Test retries, loop protection and quota cooldown together over STDIO and Streamable HTTP with single flight enabled. Check tool catalogs and a simulated publish timeout.
- Add an opt-in [HTTP read baseline](docs/development/api-resilience-baseline.md) for all eight read tools, concurrent sessions and upstream failures.

### Documentation

- Document [ADR 012](docs/development/adr/012-api-resilience.md) and a [verification plan](docs/development/api-resilience-plan.md) for read concurrency, retries, circuit breaking and shared reads on Java 21 without new dependencies.
- Record the [Trending Topics API review](docs/research/trending-topics.md) and open questions about app credentials and data handling for issue #64.
- Add an [ADR register](docs/development/adr/README.md), document Meta request limits and GHCR publishing, and include decision review in the release checklist.

## 0.11.0 — 2026-12-28

### Added

- Stop repeated failed reads before contacting Meta. HTTP sessions of the configured owner share history within one server process, including after reconnects. By default, two identical eligible failures in 30 seconds block the same call for 60 seconds. Further calls return `AGENT_LOOP_DETECTED` with `retryable=false`. A shared quota pause takes precedence.
- Protect active blocks when the 1,024-key history fills up. Reclaim expired entries on reads and expose the local rejection count as `threads.loop.rejected` when a Micrometer registry is available.
- Configure the threshold, observation window and block duration with `THREADS_LOOP_THRESHOLD`, `THREADS_LOOP_WINDOW` and `THREADS_LOOP_BLOCK`.

### Documentation

- Document the [ChatGPT staging results before and after the fix](docs/cases/2026-12-28-chatgpt-session-loop.md). The third identical read now returns `AGENT_LOOP_DETECTED`. Include a reusable case study template.
- Document the blocked read response, client stop conditions and per-process limits in English and Russian. See the [local verification report](docs/development/v0.11.0-review.md).

### Tests

- Allow two idle intervals plus one second for WebMVC session cleanup before checking for HTTP 404 in the local HTTPS test.
- Exercise loop protection over HTTP for all eight read tools. Check that blocked calls skip owner verification, changed arguments reach the fixture, and temporary failures retain the existing retry budget.
- Check read-call keys for all eight read tools, including default arguments, rejection of other subjects, JWT changes and reconnection. A three-session regression test verifies zero outbound calls during the block.
- Verify MCP session identity across JWT changes and distinguish local validation, owner checks and main reads that return the same public error.

### Changed

- Publish the multi-platform HTTP image to GHCR after stable release assets pass verification. Keep manual publication available on main.
- Explain how to pin the HTTP image using the release workflow digest in both deployment guides.

## 0.10.0 — 2026-12-28

### Added

- Allow one extra attempt for the main GET of each read tool on HTTP 502, 503 or 504 without a Graph error or `Retry-After`. The retry uses the remaining read budget and consumes a separate quota slot. Owner checks, token operations and publishing stay outside this policy.
- Shared Threads API cooldowns across MCP sessions in one process. A local sliding window allows up to 60 outbound Threads requests per minute, including owner checks. Token operations and Facebook Page requests have separate cooldowns.
- Recorded the [outbound request baseline](docs/development/meta-request-baseline.md) and tested request counts for all eight read tools with a local HTTP server.
- Added an author profile to both homepages and a shared footer with project links and contact details across the documentation site.
- Optional exact version and major.minor tags for verified GHCR images matching a published stable release. Reuse existing commit images and reject conflicting exact tags. The series tag follows the newest published patch.
- Optional manual [GHCR publication](deploy/http/README.md#ghcr) of the verified HTTP container for Linux AMD64 and ARM64, tagged by commit.

### Changed

- Verified recovery from a gateway failure through STDIO and Streamable HTTP. Added [request counts](docs/development/v0.10.0-review.md) and examples of how agents should stop on quota errors.
- Threads quota errors now report a wait in seconds from a numeric or HTTP-date `Retry-After` header. Missing or unusable delays default to 60 seconds. Clients still control when to call again.
- Documented the [Meta API quota protection plan](docs/development/v0.10.0-plan.md) with test cases for shared cooldowns and bounded read retries.
- Expanded the [roadmap](docs/ROADMAP.md) through v1.0.0 with provisional milestones for Meta API quota protection, Kubernetes, security and API compatibility.
- Documented installation from GHCR in English and Russian, including HTTPS checks and the results of the Ubuntu deployment.
- Distinguish manual HTTP image publication from build and test runs in GitHub Actions titles.

## 0.9.0 — 2026-12-28

### Added

- Added a project blog with a Russian article on MCP and REST APIs and an English summary.
- Expanded the [English](docs/en/faq.md) and [Russian](docs/ru/faq.md) FAQs with setup, search, publishing and analytics guidance.
- [Deployment plan](docs/development/v0.9.0-plan.md) and [Streamable HTTP review](docs/development/v0.9.0-review.md) covering local checks and the Ubuntu deployment with ChatGPT Web and Auth0.
- [Deployment architecture](docs/development/adr/008-http-deployment.md) for a single owner, including proxy networking, OAuth and rollback criteria.
- [Docker and Compose setup](deploy/http/README.md) for local Streamable HTTP checks without published ports or Meta credentials.
- [Optional HTTPS proxy](deploy/http/README.md) and an isolated test for MCP sessions, SSE streaming and certificate rotation.
- Local JWT validation, JWKS rotation and recovery checks, plus an [OAuth acceptance guide](deploy/http/README.md) for Inspector and ChatGPT.
- Request limits, recovery tests and a [local proxy log summary](deploy/http/alerts.awk) for the single-owner HTTPS deployment.
- Shared input schema checks for eight read tools across STDIO, HTTP and HTTPS, with reply and conversation fixtures and offline authorization checks.
- [English](docs/en/http-deployment.md) and [Russian](docs/ru/http-deployment.md) local HTTPS, update and recovery instructions, a local Compose rollback rehearsal and a read-only STDIO check for a saved v0.8.2 JAR.

### Fixed

- Fixed guide and GitHub links on both home pages so iPhones display theme-colored arrows instead of emoji.
- Disabled MCP SDK logging in the HTTP container to keep client-supplied names and session identifiers out of application logs.

## 0.8.2 — 2026-12-27

### Added

- Maven verification now checks Java formatting and five Checkstyle rules. An ArchUnit test guards dependencies between the five server packages.
- [Java style guide](docs/development/java-code-style.md) and [ADR 007](docs/development/adr/007-code-quality.md) define package responsibilities and compatibility checks for refactoring.
- [Project refactoring plan](docs/development/v0.8.2-plan.md) and [baseline review with local quality tool measurements](docs/development/v0.8.2-review.md) covering Java, packaging, CI and documentation.

### Changed

- Shared version and tag validation across CI, release documentation checks and plugin packaging. Local builds still accept `-SNAPSHOT`.
- Consolidated test clocks and private token store setup. Each test still controls its own time and files.
- Separated owner command dispatch and token provider setup from Spring startup. Existing command exit codes and transport restrictions are unchanged.
- Migrated input validation to Spring AI’s generic MCP server customizer. Invalid tool arguments still return a generic error without echoing the input.
- Updated PNG previews to use the four-argument MCP ImageContent constructor. The serialized response is unchanged.
- Separated Desktop tool selection from MCP schema and hint handling. Image publication and simulation keep their existing response formats and recovery messages.
- Shared file locking and durable writes across the text, simulated image and live image journals. Each keeps its own lock, file format and recovery rules.
- Separated image comparison from snapshot decoding and consolidated consent checks. PNG matching and JPEG tolerances are unchanged.
- Extracted Insights response mapping from the API client. Metric order, missing values, link clicks and audience breakdowns retain their existing formats.
- Separated image transport setup from the publication steps. Simulation and live publishing keep the same checks, journal transitions and recovery rules.
- Moved the owner CLI image connection check out of `ThreadsApiClient`. The command still checks Threads first and stops before contacting Facebook if that check fails.
- Renamed the internal image workflow to `ImagePublication.execute()` to reflect its use in both simulation and live mode.
- Formatted Java sources and tests, expanded wildcard imports, added braces and split grouped declarations. No runtime or protocol changes.

## 0.8.1 — 2026-12-26

### Added

- CI checks both README tool tables and localized links on documentation changes. Full builds also compare the public list with HTTP, STDIO and Desktop tool catalogs.
- Check the configured Threads profile and Facebook Page from a terminal with [`--check-image-connection`](docs/en/images.md#connection-check) before selecting an image.

### Changed

- Stable version tag pushes now check the version and documentation without rebuilding. Publishing the release still runs the full test suite and compares two clean builds before uploading assets.

### Fixed

- Maven now uses UTC for packaging so the host time zone no longer changes JAR timestamps, plugin ZIPs or their checksums.
- The English and Russian README tables now include both Desktop image tools and explain when a confirmed draft goes live.

### Removed

- Removed `threads_check_image_connection` from Desktop MCP. [Migrate saved checks to the owner CLI](docs/en/images.md#connection-check). Live publication still verifies both identities before upload.

## 0.8.0 — 2026-12-26

### Added

- Request `follower_demographics` for the connected account by country, city, age or gender. Supply one `breakdown` without dates or other metrics.
- Request `shares` for an individual post with `threads_get_insights`. Shares and reposts are reported separately.
- Account insights now return per-link click counts in `linkTotalValues` when Threads supplies them. URLs include their original query parameters.
- Six new analytics prompts in English and Russian cover audience breakdowns, links and post comparisons.
- Six example prompts in English and Russian for keyword and topic tag search, browsing more results, and following up on mentions.

### Changed

- The HTTP and STDIO tests now compare text and structured insights. Desktop package checks cover the analytics schema and invalid requests without a Meta account.

### Fixed

- Reject date ranges for `followers_count` before contacting Threads, including requests that mix follower counts with other metrics.

## 0.7.0 — 2026-12-26

### Added

- Search public Threads posts by keyword or topic tag with `threads_search_posts`. Choose recent or top results and continue with a cursor.
- List mentions of the connected profile with `threads_get_mentions`, optionally within a Unix time range. Both tools are read-only and use separate Meta permissions.

### Changed

- Updated the English and Russian setup guides for the new read permissions and documented the search results observed with test access.
- Deferred video support.

## 0.6.2 — 2026-12-26

### Added

- A bilingual documentation site with search, copyable prompts, localized author credits and metadata, a sitemap and automated accessibility checks.
- A separate GitHub Actions workflow builds and tests the site before deploying it from main to GitHub Pages.
- The GitHub Actions summary compares the M8ven trust grade for the release commit with the v0.6.1 baseline after asset verification. The result does not block publication.

## 0.6.1 — 2026-12-26

### Added

- CI checks the packaged Desktop plugin with offline fixtures before transferring release assets. The documentation tests also verify missing policies in the Git tree selected for the run.
- Extended MCP catalog checks across STDIO, HTTP and Desktop image modes. Added regression tests for plugin metadata and required privacy and security documents.

### Changed

- Run the Java tests once across three parallel CI jobs while retaining two clean builds and byte comparisons for all four release assets.
- Skip Java for documentation-only changes, avoid duplicate branch and pull request runs, and update the GitHub Actions used for checkout, Java and artifact transfer.
- Added author, homepage, repository and MIT license metadata to the Maven project and Desktop plugin. Standardized the author name as Eugene Letenkov.
- Added human-readable MCP tool titles. Image simulation and live publishing now have distinct titles and open-world hints.

### Fixed

- Marked creation of text posts and replies as additive operations. They still require write access and remain non-idempotent. Desktop confirmation is unchanged.

### Documentation

- Added a [compatibility report](docs/development/v0.6.1-review.md), instructions for repeating the M8ven check and guidance on identifying the Desktop image mode in both languages.
- Added the M8ven Score badge to both READMEs.
- Reviewed server-side write controls, client consent, token renewal and recovery after uncertain publication outcomes in the [security report](docs/development/security-compliance.md).
- Documented client access, Meta transfers, local retention and deletion in the [English](PRIVACY.md) and [Russian](PRIVACY.ru.md) privacy policies.
- Recorded the [MCP tool inventory and privacy gaps](docs/development/security-compliance.md) for the [v0.6.1 plan](docs/development/v0.6.1-plan.md).

## 0.6.0 — 2026-12-25

### Added

- Image results include stage durations, the last attempted request, its remaining budget at start and TLS retry use. Diagnostics distinguish deadline, DNS, connect, handshake, exchange, response and socket timeouts.
- Added local owner reconciliation for unfinished image posts with a known post ID. The console records manual verification and protects against duplicates for another 24 hours.
- Added `threads_check_image_connection` for live Desktop setups. With confirmation it checks both identities without reading an image, uploading, publishing or deleting anything.
- Added opt-in Desktop image publishing through a temporary Facebook Page photo. Verify the source and Threads image, remove the owned temporary copy after verification and check the post again. Live operations have a separate journal. Simulation remains the default. [Live acceptance](docs/development/v0.6.0-review.md) is in progress.
- Added optional [Desktop image previews](docs/en/images.md) and offline confirmation rehearsals. Previews and simulations never upload or publish. Existing text operations remain live.
- Simulate the full [image workflow](docs/en/images.md) offline, including Page ownership, CDN validation, container status, publication, cleanup and a second image check.

### Fixed

- Image publishing can reconnect once when TLS fails before sending a GET. After a confirmed post ID, verification, cleanup and recheck have separate time limits. Upload, creation, publication and deletion remain single-attempt operations.
- Image transport diagnostics distinguish TLS setup, HTTP exchange, response body and connection close failures without exposing network exception messages.
- Fixed post-publication verification for progressive JPEGs like the nine-scan image returned by Threads. Local uploads still require baseline JPEG or supported PNG.
- Reduced false pixel mismatches on sharp edges after JPEG recompression. Extra checks limit local color and brightness changes. PNG comparison remains exact.
- Fixed comparison of CDN JPEGs containing the verified uRGB profile from the Facebook experiment. Local files still reject ICC profiles. Source failures now distinguish image metadata, CDN validation, decoding, dimensions and pixel differences.
- Image publication now distinguishes Threads profile failures from Facebook Page failures and reports a safe reason, HTTP status and numeric API error code when available.
- Corrected v0.5.0 download links, release status and Desktop instructions in English and Russian.

### Security

- Protect offline image simulations with a separate private journal. Block duplicate submissions across Desktop processes, record intent before every simulated change and allow [local inspection](docs/en/images.md#interrupted-simulations) after a crash. Changing either credential invalidates pending previews.
- Replaced path-based reads in the offline macOS image prototype with descriptor-relative reads on APFS. The JAR includes JNA 5.17.0. Tested on Apple Silicon.

### Documentation

- Use feature names in the image guides, plugin skill, tool descriptions and confirmation forms.
- Rewrote ten prompts in everyday language and added eight more [English](docs/en/examples.md) and [Russian](docs/ru/examples.md) prompts for finding unanswered comments, drafting, confirming publication and verifying results without retrying.
- Moved the [ADR 003 implementation plan](docs/development/adr/003-token-writer-handoff-plan.md) alongside the decision and updated the journal links.
- Accepted the [Desktop image publishing architecture](docs/development/adr/006-desktop-image-publishing.md) and [v0.6.0 acceptance plan](docs/development/v0.6.0-plan.md).
- Split the [Desktop media roadmap](docs/ROADMAP.md) into image publishing for v0.6.0 and video research and publishing for v0.7.0.
- Updated the [roadmap](docs/ROADMAP.md) to prioritize media publishing, search and mentions, and analytics before server deployment.
- Reserved automatic media uploads to object storage for future Enterprise and Cloud editions. Documented why direct Desktop uploads are blocked by the Threads API URL requirement.
- Added [threads-file-test3](examples/experiments/file-consent/README.md) to test one-time confirmation before reading a local PNG.
- Documented [file selection outside the fixed Desktop folder](docs/research/chatgpt-desktop-file-selection.md) and proposed a two-folder experiment.
- Documented [media publishing requirements and open questions](docs/research/chatgpt-desktop-media-publishing.md) and [Desktop file input checks](docs/research/chatgpt-desktop-file-inputs.md).
- Updated the Desktop experiment guides and packaging scripts for their new location under `examples/experiments/`.

### Tests

- Verified a captioned JPEG on macOS before and immediately after automatic cleanup. The 24–48 hour follow-up remains open.
- Added [offline image snapshot tests and preparation](docs/development/v0.6.0-plan.md) for a limited PNG and JPEG subset.
- Added the isolated [image preview experiment](examples/experiments/image-preview/README.md) with two bundled PNGs, single-use drafts and simulated confirmations. Desktop acceptance completed. Expand the tool result to see the image.
- Tested one real image post in the standalone [Facebook Page photo experiment](examples/experiments/facebook-photo/README.md). Threads returned a matching image immediately after Facebook acknowledged deletion of the temporary source. The 24–48 hour read-only check is pending.
- Added a 15-second portrait MP4 with AAC, MP4 edit list detection, a one-time test for existing drafts and read-only container diagnostics.
- Both [video experiments](examples/experiments/facebook-video/README.md) returned Threads container status `ERROR` with reason `UNKNOWN`. The portrait test reused the same Facebook draft after verifying the CDN bytes. Both Facebook copies contained MP4 edit lists. The cause remains unconfirmed.
- Switched the sample image and video to purple and mint. Read-only checks still recognize previously published test cards.
- Added an isolated [Desktop attachment probe](examples/experiments/file-input/README.md) for testing file metadata without downloading or publishing media.
- Added a separate [local PNG probe](examples/experiments/file-path/README.md) to check one known test file by path.
- Accepted [one-file access in Desktop](docs/development/adr/005-desktop-media-access.md) for a local PNG experiment. No production permissions changed.
- Added [threads-file-test4](examples/experiments/file-folders/README.md) to test two configurable private PNG folders with per-file confirmation.
- Added [release documentation checks](docs/development/testing.md#release-documentation-gate) to CI and the pre-tag release command.

## 0.5.0 — 2026-12-25

### Added

- The local Desktop ZIP supports text posts and replies. Enable posts with `threads.publish-enabled` and additionally set `threads.reply-enabled` for replies. Both default to false. HTTP remains read-only.
- The [publish-to-threads skill](plugin/skills/publish-to-threads/SKILL.md) keeps drafts local and asks for approval in chat. The Desktop server requires a separate affirmative MCP form response within 90 seconds for each write.
- Desktop checks token permissions at import, renewal and first use of a stored token generation. It rechecks the account before publishing. Failed permission checks block writes.
- A local journal blocks duplicate submissions. Use `--reconcile-publication` to resolve uncertain outcomes without sending another request. Errors identify the failed step and include HTTP status and numeric Meta error codes when available.
- [Single-post reads](docs/en/tools.md#threads_get_thread) now include the optional author field `username`. The post list is unchanged.

### Fixed

- Desktop waits up to 30 seconds for a container to become ready. After `IN_PROGRESS`, it checks status every two seconds without repeating either write.

### Documentation

- Added [English](docs/en/publishing.md) and [Russian](docs/ru/publishing.md) publishing and recovery guides. Documented the [Desktop confirmation trust model](docs/development/adr/004-desktop-publishing.md).

### Tests

- Two local v0.5.0 builds produced [identical JARs, ZIPs and checksums](docs/development/v0.5.0-review.md#local-v050-candidate).
- The owner completed 11 checks on macOS with the standard snapshot, including a live post and a direct reply. The author field was verified separately after the change and after a private Plugin Creator update.
- The updated build passed 419 Maven, 24 Python and 5 Node.js tests. The [verification report](docs/development/v0.5.0-review.md) covers offline confirmation tests, local marketplace upgrades and rollback, and remaining release checks.

## 0.4.0 — 2026-12-24

[Release notes](docs/releases/v0.4.0.md) · [Verification report](docs/development/v0.4.0-review.md)

### Added

- Added the local [Threads MCP plugin](docs/en/plugin-installation.md) for read-only Codex sessions. The ZIP bundles the server and a profile-check skill. Java 21 is required separately.
- Added [shared STDIO storage](docs/en/shared-stdio.md) for multiple local sessions with one account. One process renews the token and the others reload it. Existing exclusive stores require an explicit transition.
- Added ten [English](docs/en/examples.md) and [Russian](docs/ru/examples.md) prompts, including a six-tool check that omits account data.

### Security

- Verify the Threads owner before creating the shared store. After successful import, only the numeric user ID remains in `~/.threads-mcp/config.properties`. The private token file is unencrypted.
- Check archive paths, size limits, private resources, manifests, the embedded JAR and SHA-256 before distribution.

### Tests

- Added tests for first launch, concurrent sessions, renewal, writer handoff and recovery.
- Compare two clean builds and simulate release uploads in CI. A separate job verifies existing assets and uploads missing files for a published stable release.

## 0.3.0 — 2026-12-23

[Release notes](docs/releases/v0.3.0.md) · [Verification report](docs/development/v0.3.0-review.md)

### Added

- Added optional [Threads token management](docs/en/configuration.md#managed-tokens) for one account. Manual configuration remains the default.
- Added server-side token exchange, scheduled renewal, expiry warnings and bounded retries. Existing MCP sessions can use the renewed token without restarting.
- Updated the POSIX launcher and private tunnel example to reuse an initialized token store.

### Security

- Added owner verification before switching credentials. The tunnel can reuse the store without receiving the Threads app secret.
- Added private file storage on macOS and Linux with exclusive locking and atomic replacement. File permissions restrict access. The store does not encrypt tokens.
- Added integration tests for renewal in active STDIO and Streamable HTTP sessions, JWT isolation, write timeouts and recovery after error 190.

### Documentation

- Documented [client checks](docs/development/v0.3.0-review.md#client-checks) for Inspector, Codex and ChatGPT.
- Added [recovery and rollback instructions](docs/en/configuration.md#recovery-and-rollback) for reauthorization, restart and a return to manual mode.

## 0.2.0 — 2026-12-23

[Release notes](docs/releases/v0.2.0.md) · [Verification report](docs/development/v0.2.0-review.md)

### Added

- Added an optional [Streamable HTTP profile](docs/en/streamable-http.md) for one owner at `/mcp`. It exposes the same six read tools as default STDIO. Existing STDIO launch commands still work.
- Added a [private OpenAI Tunnel example for macOS](docs/en/openai-tunnel.md) with a local check, a test without Meta credentials and an explicit live read mode.

### Security

- Restricted HTTP to loopback. The server validates the JWT signature, issuer, audience, expiry, owner and `threads.read` scope. It advertises OAuth resource metadata and checks the Origin header when present.
- HTTP startup rejects configurations that enable writing or diagnostic ping. The two optional publishing tools remain exclusive to STDIO.
- After authorization, invalid, unsupported or repeated `MCP-Protocol-Version` headers return HTTP 400. Added regression tests for session isolation, expiry and reconnection.

### Documentation

- Added [English](README.md) and [Russian](README.ru.md) entry points, a [documentation index](docs/README.md), request and response examples for [all eight tools](docs/en/tools.md) and a [credential-free Inspector walkthrough](docs/en/getting-started.md).
- Documented [deployment behind an HTTPS proxy](docs/en/http-deployment.md) and the scope of the [ChatGPT tunnel test](docs/development/v0.2.0-review.md).
- Added [developer guides](docs/development/architecture.md), contribution and security policies, and GitHub templates. Preserved milestone reports in the [archive](docs/archive/README.md).

## 0.1.0 — 2026-12-21

[Release notes](docs/releases/v0.1.0.md) · [Verification history](docs/archive/v0.1.0/build-status.md)

### Distribution

- Licensed under the [MIT License](LICENSE).
- The executable Java 21 JAR uses STDIO. [Verification instructions](docs/releases/v0.1.0.md#verify-the-executable-jar) cover the companion SHA-256 file.

### Added

- Local Java 21 MCP server for one Threads account over STDIO. Spring AI provides the MCP integration.
- Six default tools for profiles, paginated posts, individual posts, account and post insights, replies and conversations.
- Two opt-in tools for text posts and replies. The server checks container readiness once and never retries a write automatically.
- [Client configurations](examples), a [POSIX launcher](scripts/run_local.py) for private settings, [Meta setup](docs/en/meta-setup.md) and [MCP verification instructions](docs/en/mcp-inspector.md).
- Maven Wrapper 3.3.4 with Maven 3.9.9 and distribution checksum. CI compares two clean builds, checks packaged resources and exercises STDIO without credentials.

### Validation and error handling

- Reject unexpected tool arguments before HTTP, including a reply target supplied to standalone post creation. Schema validation errors can have text-only MCP content.
- Reject mismatched post IDs and duplicate requested metrics. Return only requested insights and preserve missing values.
- Check the server version against the executable JAR manifest during initialization. Smoke tests require stdout EOF and a successful process exit.
- See the [pre-release review](docs/archive/reviews/m4-1-review.md) and [regression checks](docs/archive/reviews/m4-2-verification.md).
