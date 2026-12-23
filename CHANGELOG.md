# Changelog

## Unreleased

## [0.3.0](docs/releases/v0.3.0.md) — 2026-12-23

- Added optional [Threads token management](docs/development/v0.3.0-plan.md) for a single account. Manual configuration remains the default. The release JAR v0.2.0 does not include this feature.
- Added server-side exchange and refresh, expiry warnings, bounded retries and owner verification before switching credentials. Existing MCP tools use the updated token without restarting.
- Added private Unix file storage with exclusive locking and atomic replacement. File permissions restrict access. Tokens are not encrypted by the store.
- Updated the POSIX launcher and private tunnel example. The tunnel can reuse an initialized store without receiving the Threads app secret.
- Added integration tests for token renewal in active STDIO and Streamable HTTP sessions, restart recovery, JWT isolation and write timeouts.
- Documented [MCP client checks](docs/development/v0.3.0-plan.md) for Inspector, Codex and Kimi Code, including a Codex connection limitation with single-process token storage.
- Added [recovery instructions](docs/en/configuration.md#recovery-and-rollback) and a regression test for error 190, restart and manual rollback.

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
