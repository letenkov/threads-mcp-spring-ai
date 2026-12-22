# Changelog

## [0.2.0](docs/releases/v0.2.0.md) · Pending release

- Reject invalid, unsupported or repeated MCP protocol version headers with HTTP 400 after authorization. Added regression tests for session isolation, expiry and reconnection.
- Added [deployment steps](docs/en/http-deployment.md) and [transport review results](docs/development/v0.2.0-review.md).
- Added an opt-in [Streamable HTTP profile](docs/en/streamable-http.md) for a single owner with JWT authorization, OAuth resource metadata, Origin checks and six read tools. STDIO remains the default. See the [v0.2.0 verification plan](docs/development/v0.2.0-plan.md).

- Linked each tool in both READMEs to its request and response examples and clarified that writes are disabled by default.
- Added [developer guides](docs/development/architecture.md), contribution and security policies, and GitHub templates. Preserved milestone reports in the [archive](docs/archive/README.md).
- Added [English and Russian guides](docs/README.md) for Meta setup, clients, Inspector, all eight tools, publishing, limits and troubleshooting.
- Added [English](README.md) and [Russian](README.ru.md) entry points, a [documentation index](docs/README.md) and a credential-free MCP Inspector walkthrough for the downloaded JAR.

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
