# Changelog

## Unreleased

### Added

- Desktop now [checks token permissions](docs/development/threads-api.md#desktop-scope-verification-unreleased) at import, renewal and first use of a stored generation. If the check fails, reads can continue and Desktop publishing stays blocked.
- Added opt-in Desktop tool discovery through `threads.publish-enabled` and `threads.reply-enabled` in the private configuration file. Both default to false. Replies require posts. The packaged plugin still blocks Desktop writes even when both tools are visible.
- Added a private publication journal and an interactive `--reconcile-publication` command for unresolved local operations. The command cannot send posts.

### Documentation

- Documented the [fixture-only publishing flow and recovery procedure](docs/development/v0.5.0-plan.md#контракт-p3).
- Documented the [Desktop confirmation trust model](docs/development/adr/004-desktop-publishing.md) and [v0.5.0 implementation plan](docs/development/v0.5.0-plan.md). The released plugin remains read-only.

### Tests

- Verified all four Desktop grants during an isolated import with a live token. The local ZIP exposed six read tools before and after restart. No token renewal or publication was requested.
- Added an isolated [Desktop acceptance plugin](experiments/desktop-acceptance/README.md) with synthetic data and a mock HTTP transport. The [manual Desktop checks](docs/development/v0.5.0-plan.md#ручные-проверки-в-chatgpt-desktop) returned the expected codes, including separate decisions in two chats.
- Observed that Desktop listed only the manually configured server when it shared a name with the test plugin's MCP server. Check the registration source before calling a tool.
- Verified [Desktop replies on fixtures](docs/development/v0.5.0-plan.md#результаты-p4) with exact target IDs, context checks before both requests and duplicate protection per target. The [P5 read-only check](docs/development/v0.5.0-plan.md#результаты-p5) confirmed the fields for one post and one direct reply. No live writes were attempted.
- Exercised form confirmation, duplicate prevention across processes, token changes, interrupted writes and recovery with a simulated Threads API. See [P3 results](docs/development/v0.5.0-plan.md#результаты-p3).
- Added an isolated [MCP confirmation probe](experiments/elicitation/README.md) for local Codex sessions. It uses fixed examples and cannot publish to Threads.
- Tested unanswered forms, disconnected clients, persistent tool approval settings and conflicting MCP registrations in temporary profiles.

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
