# Changelog

## Unreleased

### Documentation

- Defined the [v0.4.0 release plan](docs/development/v0.4.0-plan.md) for the local Threads MCP plugin and its first-run storage checks.

- Documented shared STDIO setup, recovery and rollback in [English](docs/en/shared-stdio.md) and [Russian](docs/ru/shared-stdio.md). The [private package report](docs/research/codex-desktop-shared-stdio.md) records two local Codex sessions and a verified writer handoff.

### Added

- Added [opt-in shared token management for read-only STDIO](docs/development/testing.md#shared-stdio). It requires an existing v2 store and automatic renewal. The default managed mode continues to use v1.

### Internal

- Added [v2 renewal snapshots](docs/development/testing.md#token-store-formats) with bounded reads and atomic updates under the writer lock. No automatic migration occurs.
- Added internal [v2 writer election and handoff](docs/development/testing.md#local-writer-handoff) with a shared maintenance lock.
- Added [v2 token reloads](docs/development/testing.md#shared-token-reads) before API requests. Concurrent requests share an owner check, and late authorization failures apply only to the snapshot used by the request.
- Added internal [v2 renewal recovery](docs/development/testing.md#writer-renewal-recovery). A new writer respects saved retry deadlines and stops automatic renewal after an uncertain result.
- Added internal [token store maintenance commands](docs/development/testing.md#token-store-maintenance) for explicit migration, rollback and recovery. Only the test harness runs them.

### Tests

- Added a [two-process STDIO regression test](docs/development/testing.md#exclusive-v1-token-store) for the existing exclusive token store, with renewal enabled and disabled.
- Added [multi-process STDIO tests](docs/development/testing.md#shared-stdio-handoff) for concurrent reads, writer handoff, pauses, interrupted renewal and rate limits on macOS and Linux.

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
