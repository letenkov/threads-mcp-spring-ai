# M7.0.1 · ChatGPT Desktop and local STDIO

24 December 2026 · [M7.0 HTTP experiment](chatgpt-plugin-packaging.md) · [Roadmap](../ROADMAP.md) · [Server verification](../development/v0.3.0-review.md)

**Result — local STDIO passed in Codex on this Mac.** With This computer selected, the owner discovered six read tools and received the expected missing-token response from the bundled server. The first regular ChatGPT session exposed no tools. Keep the existing HTTP path for ChatGPT while evaluating desktop distribution separately. This experiment does not change the release plan.

## What the two packages do

| Property | M7.0 private HTTP setup | M7.0.1 desktop experiment |
|---|---|---|
| Server | Separately started Java process | Java 21 starts the bundled JAR on demand over STDIO |
| Connection | Existing registered HTTP app through a private tunnel | Local child process, without a tunnel, app ID, port or HTTP JWT |
| Package | Portable skill, followed by private app binding | Manifest, MCP configuration, skill and JAR |
| Evidence | Owner confirmed a live profile read in ChatGPT | Codex discovered six read tools. Local protocol test passed without credentials |
| Access | Private HTTP setup for one owner | Test deliberately excludes account access and writes |

[OpenAI's desktop submission guide](https://developers.openai.com/plugins/deploy/desktop-only) describes local execution in desktop threads, a root `mcp.json`, STDIO, a bundled server and `${PLUGIN_ROOT}`. Public submission of a local MCP server requires partner approval. Public submission is outside this project. The [ChatGPT plugin guide](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt) describes personal ZIP import on the web where permitted and local apps on Desktop. The desktop result below applies to one installation. Local tools are unavailable on web and mobile.

## Test package

The local experiment produced `threads-stdio-test-0.1.0.zip` (39,258,942 bytes) and an adjacent SHA-256 file under `target/m7-desktop-test/`. Maven Clean removes these files. The archive is a disposable local artifact, outside Git and GitHub Releases. Version 0.1.0 identifies the experiment only.

| File | Purpose |
|---|---|
| `plugin.json` | Portable manifest for a separate test plugin named `threads-stdio-test` |
| `mcp.json` | One STDIO server. Command `java`, arguments starting with `-jar` and `${PLUGIN_ROOT}/server/threads-mcp-spring-ai.jar`, working directory `${PLUGIN_ROOT}` |
| `server/threads-mcp-spring-ai.jar` | Unmodified v0.3.0 JAR. Requires the host to provide Java 21 |
| `skills/check-local-stdio/SKILL.md` | Asks the client to use only the local server and report the observed result without guessing or falling back to HTTP |

The command loads the packaged Spring configuration, selects the default profile, sets empty token and owner values, and turns off writes, token management, automatic renewal and bootstrap ping. No private settings or app registrations were packaged. The sample intentionally cannot fetch a real profile. Local execution changes the MCP transport only. A future authenticated read would still require Meta access and could send tool results to ChatGPT.

## Observed results on macOS

- ChatGPT app version 26.1218.51550 was present. Desktop automation failed before the plugin UI opened. The initial automated run did not import the plugin or change the account.
- The JAR matched the [published v0.3.0 checksum](../development/v0.3.0-review.md). Both [manifest](https://agent-plugins.org/schemas/1.0.0/plugin.schema.json) and [MCP configuration](https://agent-plugins.org/schemas/1.0.0/mcp.schema.json) passed JSON Schema validation. Skill metadata, ZIP CRC, identical repeat builds and the SHA-256 check passed.
- A temporary test harness extracted the ZIP into a directory containing spaces, substituted the root path and supplied the manifest command to the [STDIO smoke test](../../scripts/smoke_stdio.py). Java 21.0.13 negotiated MCP 2025-11-25 and reported server v0.3.0. Only six read tools appeared, even with synthetic write and token management flags enabled in the parent environment. A single local profile call returned the expected `NOT_AUTHORIZED`. The process exited cleanly on EOF. No Meta request was needed.
- Codex CLI 0.179.0 installed the extracted directory via a temporary local marketplace with isolated HOME and CODEX_HOME. The MCP listing resolved the bundled JAR path. Codex app-server discovery reported profile, recent posts, single post, replies, conversation and insights. The temporary profile was discarded. This did not test the ChatGPT ZIP importer.

## First ChatGPT attempt · discovery blocked

The owner reported no local tools. No profile call ran and no MCP error code was returned. The expected missing-token response applies only after successful discovery.

All four original files in the local plugin cache matched the archive byte for byte. The cached copy also contained compatibility manifests at `.mcp.json` and `.codex-plugin/plugin.json`. An isolated Codex installation of this cached directory discovered all six read tools again.

The desktop log recorded local discovery attempts followed by a zero view count. This counts views, not tools. No matching Java process was running at the later process check. Neither observation establishes whether the host launched the JAR during the original attempt. The cause remains open.

## Codex desktop retest · passed without credentials

On 24 December 2026 the owner selected Codex → [Work in → This computer](https://learn.chatgpt.com/docs/environments/modes) and used only `threads-stdio-test`. The owner reported no manual server start, terminal commands or other connections.

| Check | Owner-reported result |
|---|---|
| Discovery | `threads_get_conversation`, `threads_get_insights`, `threads_get_profile`, `threads_get_replies`, `threads_get_thread`, `threads_get_threads` |
| Single call | `threads_get_profile({})` returned `isError: true`, `code: NOT_AUTHORIZED`, `retryable: false` |
| Account data | No profile returned. The test package explicitly supplies an empty token. This result cannot establish whether the owner's actual token is valid. |

The tool response confirms local execution without an HTTP tunnel in Codex. The original ChatGPT discovery failure remains unexplained. Local execution in regular ChatGPT, authenticated profile reads and restart behavior still need separate tests.

## Decision for M7.1 review

Keep the tested HTTP approach for ChatGPT and the existing [local STDIO instructions](../en/installation.md) for compatible clients. Before adding a desktop release artifact, test a fresh session and shutdown, then design per-user configuration outside the archive. Keep writes disabled and ensure only one process owns a managed token file. Obtain separate approval before testing an authenticated read.
