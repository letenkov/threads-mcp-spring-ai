# Frequently asked questions

[Documentation](../README.md) · [Русский](../ru/faq.md) · v0.6.0

## Can I try it without ChatGPT, an LLM or a Meta account?

Yes. Use the [first call](getting-started.md). To read real data use [Inspector with a Threads user token](mcp-inspector.md). No AI model is required for either path.

## Where is the URL for ChatGPT?

The [local plugin](plugin-installation.md) in Codex runs without a URL. For a remote connection, use [OpenAI Tunnel](openai-tunnel.md) for a private test or configure [HTTPS and OAuth](http-deployment.md). The Inspector browser URL is local to Inspector.

## Does the JAR need Maven or Python?

Java 21 and a local STDIO client are enough to use the [release JAR](installation.md). Python is needed for the optional launcher and the repository smoke tests. Inspector uses Node.js.

## Why does listing tools work while reads fail?

The tool list describes the local catalog. Starting Desktop can trigger owner and permission checks, but the list alone cannot confirm that a read will succeed. Follow [troubleshooting](troubleshooting.md).

## Does the server renew my token automatically?

The Desktop plugin enables shared token renewal automatically. The standalone JAR defaults to manual mode. To enable [automatic renewal](configuration.md#managed-tokens),
configure private file storage and both token management flags. Checks run only
while the server is running. An expired or revoked token requires reauthorization.

## Can I reply to a particular comment?

Yes. Find its ID with [conversation or replies](tools.md), confirm that exact comment and use the reply tool. Passing a thread ID to the standalone creation tool is rejected. Review [publishing](publishing.md) first.

## Can I export historical analytics or schedule a post?

The server returns available metrics on request and does not store history or queue jobs. See [limits](limitations.md).
