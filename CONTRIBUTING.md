# Contributing to Threads MCP Spring AI

Start with the [user guides](docs/README.md), [architecture](docs/development/architecture.md)
and [roadmap](docs/roadmap.md). The current server is a local, single-account STDIO
application. Discuss transport changes, additional permissions or new dependencies
before implementing them.

## Choose a channel

- For unexpected behavior, search [existing issues](https://github.com/letenkov/threads-mcp-spring-ai/issues)
  and use the bug report form. Include a minimal synthetic example, versions and expected behavior.
- For a documentation correction, link the page and explain where the instructions failed.
- For a feature request, describe the task, who needs it and what should remain out of scope.
- For possible vulnerabilities or exposed credentials, follow [SECURITY.md](SECURITY.md).
  Keep sensitive details out of issues, pull requests, screenshots and logs.

## Prepare a change

1. Work in a branch based on current `main`. Keep unrelated edits separate.
2. Follow the [build instructions](docs/development/building.md). Use JDK 21, the checked-in Maven Wrapper and Python 3.
3. For behavior changes add regression tests. Use synthetic fixtures in the [test suite](docs/development/testing.md).
   Never point tests at a real account or commit a private .env file.
4. Update affected examples, English and Russian user pages and the Unreleased section of the [changelog](CHANGELOG.md).
   For Markdown changes check relative paths, headings and code blocks. Use release-specific links when citing historical source lines.
5. Review your diff for secrets, unrelated changes and generated files. Use a short commit subject such as `docs: clarify the Inspector setup`.

## Verify and submit

Run the [complete checks](docs/development/testing.md#local-verification) before requesting review.
For a documentation-only change, also follow the changed instructions from a clean folder.
Report any checks you could not run and why.

Open a pull request against `main`. Describe the problem, scope, verification results,
limitations and any change to permissions or public tool behavior. Use sanitized
output only. Review CI results and address failures before merge.
