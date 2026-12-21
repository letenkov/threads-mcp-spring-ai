# Changelog

## Unreleased — 0.1.0-SNAPSHOT
- Stabilize JAR timestamps and compare two clean builds in CI. Reject root-level private environment files in Git and environment files or fixtures in the JAR.
- Added [Codex and JSON client examples](examples) and updated setup, validation and publishing instructions for M4.3.
- [M4.2](docs/M4_2_VERIFICATION.md) rejects unexpected tool arguments before HTTP, including a reply target on standalone posts. SDK validation errors use a safe INVALID_ARGUMENT message.
- Reject mismatched post IDs and duplicate requested metrics. Return only requested insights.
- Require a clean JAR exit and stdout EOF before reporting smoke test success.
- Recorded the [M4.1 review](docs/M4_1_REVIEW.md), including a release blocker for unexpected publishing arguments.
- M3 adds opt-in text posts and replies, a container readiness check and non-retryable write errors. Verified one approved live post and one reply through the API.
- Confirmed discovery of all six read tools in Codex CLI via the local launcher.
- Verified all six read tools against Meta over STDIO, including pagination and both insight targets.
- Added an opt-in POSIX launcher for private read-only .env settings and tests with synthetic values.
- Added a Russian guide to Meta developer registration, Threads tester invitations and read-only user tokens.

- Added Maven Wrapper 3.3.4 with Maven 3.9.9 and distribution checksum. CI uses the wrapper.
- Added a Russian MCP verification guide with Inspector and Codex instructions.
- M0 verified local STDIO initialization and opt-in diagnostic ping with a cached packager.
- M1 added single-account configuration, bearer authentication, safe API errors, profile and paginated posts.
- M2 added account and post insights, replies, conversations and fixture-backed STDIO tests.
- Six read-only tools are available. See docs/BUILD_STATUS.md for build and live verification limits.
