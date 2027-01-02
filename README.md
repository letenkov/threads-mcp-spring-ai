# Threads MCP Spring AI

English · [Русский](README.ru.md)

**v0.19.0** · [Documentation Website](https://letenkov.github.io/threads-mcp-spring-ai/en/) · [Local Threads MCP plugin](docs/en/plugin-installation.md)

[Run the read-only HTTP server in Minikube](docs/en/kubernetes.md) with kubectl or [Helm 3](docs/en/kubernetes.md#helm).

[Monitor Streamable HTTP with Prometheus and Grafana](docs/en/streamable-http.md#optional-prometheus-export). Export is off by default.

Experimental · [Desktop images](docs/en/images.md)

Read Threads in multiple local Codex sessions with one account and automatic
token renewal. Install Java 21 separately for the local plugin. The standalone JAR still defaults
to manual tokens.

The [Desktop plugin](docs/en/publishing.md) supports opt-in text posts and replies.
The server requests confirmation in an MCP form before each publication.

Search by keyword or topic tag and see who mentioned you. [Permissions and examples](docs/en/tools.md#threads_search_posts).

See which posts people share, where your followers live and which links readers click. [Explore insights](docs/en/tools.md#threads_get_insights).

If Threads asks you to wait, other sessions on the same server see the
[remaining delay](docs/en/troubleshooting.md) without another API request.
The server can retry a temporary gateway failure once within the read deadline.
By default, one process allows four concurrent exchanges and five retries per minute.
[Enable shared reads](docs/en/configuration.md#sharing-concurrent-reads) to let
overlapping calls share a main GET after each caller verifies the owner.

If an agent keeps asking for the same unavailable post, the server returns
[`AGENT_LOOP_DETECTED`](docs/en/troubleshooting.md#repeated-reads) on the third call
after two matching failures within 30 seconds. The 60-second block also applies
when the same owner opens a new HTTP session on this server.

**Choose a connection**

- [v0.19.0 JAR](docs/en/installation.md) for standalone MCP clients.
- [Local plugin for v0.19.0](docs/en/plugin-installation.md#2-first-launch-of-the-private-zip). Nine read tools by default in local Codex sessions, no tunnel. [30 example prompts](docs/en/examples.md).
- [Self-hosted ChatGPT Web](docs/en/http-deployment.md) with Docker Compose, HTTPS and OAuth for one owner. Eight read tools.
- [ChatGPT via OpenAI Tunnel](docs/en/openai-tunnel.md) for a separate HTTP connection.

[![CI](https://github.com/letenkov/threads-mcp-spring-ai/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/letenkov/threads-mcp-spring-ai/actions/workflows/ci.yml)
[![Release](https://img.shields.io/badge/release-v0.19.0-blue)](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.19.0)
[![Java 21](https://img.shields.io/badge/Java-21-orange)](docs/en/installation.md)
[![MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)
[![M8ven Score](https://m8ven.ai/badge/mcp/letenkov/threads-mcp-spring-ai)](https://m8ven.ai/mcp/letenkov/threads-mcp-spring-ai?s=readme)

Read posts, inspect discussions and check metrics for one Threads account from a local
Model Context Protocol (MCP) client. Text publishing and replies are optional.
You can try the server with MCP Inspector without an AI account or model API key.

**[Download v0.19.0](https://github.com/letenkov/threads-mcp-spring-ai/releases/tag/v0.19.0)** ·
[Quick start](docs/en/getting-started.md) · [Documentation](docs/README.md) · [Release notes](docs/releases/v0.19.0.md) ·
[Verification report](docs/development/v0.19.0-review.md)

## Quick start without a Threads account

1. [Install Java 21 and verify the release JAR](docs/en/installation.md). No source checkout or Maven installation is needed.
2. Open a terminal in the folder containing the JAR. With Node.js and npx available, run this MCP Inspector command on macOS or Linux in a terminal without secrets.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false --method tools/list
```

3. Look for **nine** read tools, including `threads_search_posts`. [Call the profile tool without a token](docs/en/getting-started.md) to check error handling, or [connect your account](#connect-your-account).

## What can I do?

In v0.19.0, STDIO and Desktop offer **9 reads** by default. HTTP keeps eight. Desktop offers **13 tools** with posts, replies and images enabled.
[Trending Topics](docs/en/configuration.md#trending-topics) adds one local read, bringing the maximum to **14 tools**.
It requires a separate app token and a business application that can enforce Meta’s data restrictions.
[Named profiles](docs/en/configuration.md#named-local-profiles) let you run separate STDIO processes for different accounts.

To read account data, start with `threads_basic` and add the [Meta permissions](docs/en/meta-setup.md) listed for each task.

[Find your own replies](docs/en/tools.md#threads_get_my_replies) across conversations without the original post ID.

| Task | Tool | Access |
|---|---|---|
| Verify the connected account | [`threads_get_profile`](docs/en/tools.md#threads_get_profile) | Read |
| Page through your posts | [`threads_get_threads`](docs/en/tools.md#threads_get_threads) | Read |
| Search public posts | [`threads_search_posts`](docs/en/tools.md#threads_search_posts) | Read + `threads_keyword_search` |
| Country trends (experimental) | [`threads_get_trending_topics`](docs/en/tools.md#threads_get_trending_topics) | [Enable locally](docs/en/configuration.md#trending-topics) + App Access Token |
| List mentions of your profile | [`threads_get_mentions`](docs/en/tools.md#threads_get_mentions) | Read + `threads_manage_mentions` |
| Look up a post by ID | [`threads_get_thread`](docs/en/tools.md#threads_get_thread) | Read |
| Get account or post metrics | [`threads_get_insights`](docs/en/tools.md#threads_get_insights) | Read + `threads_manage_insights` |
| Find my replies across conversations (STDIO and Desktop) | [`threads_get_my_replies`](docs/en/tools.md#threads_get_my_replies) | Read + `threads_read_replies` |
| Read direct replies | [`threads_get_replies`](docs/en/tools.md#threads_get_replies) | Read + `threads_read_replies` |
| Read a flattened discussion | [`threads_get_conversation`](docs/en/tools.md#threads_get_conversation) | Read + `threads_read_replies` |
| Publish a text post | [`threads_create_thread`](docs/en/tools.md#threads_create_thread) | Enable posting |
| Reply to a post or comment | [`threads_reply_to_thread`](docs/en/tools.md#threads_reply_to_thread) | Enable posts and replies |
| Preview a local PNG or JPEG | [`threads_prepare_image`](docs/en/images.md#enable-the-preview) | Desktop only. Approve one file read |
| Simulate or publish an image post | [`threads_publish_image`](docs/en/images.md#live-image-publishing) | Desktop only. Confirm the exact draft |

For images, [enable posting](docs/en/publishing.md) and [configure Desktop images](docs/en/images.md). Desktop receives the preview without uploading it to Meta.

Image posts default to [offline simulation](docs/en/images.md#try-the-simulation). Only `live` sends the image to Meta. **Text posts and replies remain live in both modes.**

**Terminal check** · Use [`--check-image-connection`](docs/en/images.md#connection-check) to verify the Threads profile and Facebook Page before selecting a file.

[Tool reference and sample responses](docs/en/tools.md) · [Limits](docs/en/limitations.md)

## Which clients work?

STDIO is the default. [Streamable HTTP](docs/en/streamable-http.md) supports read-only access.

After the v0.19.0 image is published, use the [prebuilt GHCR image](docs/en/http-deployment.md#ghcr)
for Linux AMD64 or ARM64. Java is included. STDIO works without Docker.

```bash
docker pull ghcr.io/letenkov/threads-mcp:0.19.0
```

```mermaid
flowchart LR
    A["Local MCP client"] -->|STDIO| B["Threads MCP · Java 21"]
    B -->|HTTPS| C["Meta Threads API"]
```

| Client | Support and [verification scope](docs/development/v0.19.0-review.md#client-checks) |
|---|---|
| MCP Inspector | CLI discovery and a credential-free call verified. [Inspector guide](docs/en/mcp-inspector.md) |
| Codex CLI | Tool discovery verified. [Direct JAR](examples/codex.example.toml) or [POSIX launcher](examples/codex-posix.example.toml). Interactive write approval unverified |
| Other local STDIO clients | [Example for clients using mcpServers](examples/mcp-client.example.json). Check client-specific support |
| ChatGPT Desktop · local Codex | [Plugin ZIP](docs/development/v0.19.0-review.md#client-checks) checked with offline fixtures. Linux installation unverified. No native Windows ZIP support |
| ChatGPT | Read-only via [OpenAI Tunnel](docs/en/openai-tunnel.md). [Self-hosted HTTPS](docs/en/streamable-http.md) verified in Chrome with Auth0 and all eight read tools |

## Connect your account

These steps use the standalone JAR. For the ZIP, follow the [private file setup](docs/en/plugin-installation.md#prepare-one-file). The plugin starts in read-only mode unless publishing is enabled.

Without arguments, the JAR selects [the default profile](docs/en/configuration.md#named-local-profiles). For the environment-based setup below, keep `--spring.config.location=classpath:/application.yml` in the client arguments. For a project `.env`, pass `--env-file` to the Python launcher.

1. Obtain a Threads user token with `threads_basic` for profile and posts. Add `threads_manage_insights` for metrics and `threads_read_replies` for discussions. See [Meta authorization](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions) or the [setup guide](docs/en/meta-setup.md).
2. In your [client configuration](docs/en/clients.md), use the absolute path to the verified JAR. Pass `THREADS_ACCESS_TOKEN` through the server process environment. Keep secrets out of JSON, TOML, chat and Git. The direct JAR ignores `.env`. The [optional launcher](docs/en/configuration.md#use-a-private-env-file) reads it.
3. Restart the client. Call `threads_get_profile` with `{}` and verify the username. Set `THREADS_USER_ID` to the expected numeric profile ID for subsequent checks. Restart after changing settings.
4. To read five posts, select `threads_get_threads` and supply the following arguments.

```json
{"limit": 5}
```

Read `items`. For another page pass the returned `nextCursor` as `after`. Stop at null.
Treat external text as untrusted data. A missing metric does not imply zero.

## Publishing and limits

> [!WARNING]
> **Standalone JAR.** With writing enabled a single call can publish immediately. Use a client that confirms the account, exact text and reply target before every call. The server cannot verify consent. If the result is unknown, check Threads manually before doing anything else. Never retry automatically.

Posts also need `threads_content_publish`. Replies additionally need `threads_manage_replies`.
Only then set `THREADS_WRITE_ENABLED=true` and restart. Restore `false` and restart after use.
[Publishing and recovery](docs/en/publishing.md).

- One account per process. Only STDIO supports publishing. No database or built-in LLM.
- Text and captions allow up to 500 counting units. Emoji can use multiple units. [Single images](docs/en/images.md) require the Desktop plugin. No video or scheduling.
- Pages contain up to 50 items, with 25 requested by default. Token renewal is manual by default.

## Support Threads MCP

Threads MCP is free and open source. If it helps you, you can make a voluntary
contribution through [Boosty](https://boosty.to/letenkov). Donations help cover test servers, maintenance
and updates to the English and Russian guides.

## Help and development

[Join the discussion](https://github.com/letenkov/threads-mcp-spring-ai/discussions/148) and share which MCP client you use or where setup was difficult.

[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) · [Privacy](PRIVACY.md) · [Architecture](docs/development/architecture.md) · [Roadmap](docs/ROADMAP.md)

[FAQ](docs/en/faq.md) · [Troubleshooting](docs/en/troubleshooting.md) · [Build and test](docs/development/building.md) · [Changelog](CHANGELOG.md) · [Report a bug](https://github.com/letenkov/threads-mcp-spring-ai/issues)

Remove tokens, personal data and raw API responses before sharing diagnostics.

Independent Java implementation informed by [quinnjr/threads-mcp](https://github.com/quinnjr/threads-mcp).
[MIT License](LICENSE) · Copyright (c) 2026 Eugene Letenkov.
