# Frequently asked questions

[Documentation](../README.md) · [Русский](../ru/faq.md) · v0.1.0

### Can I try it without ChatGPT, an LLM or a Meta account?

Yes. Use the [first call](getting-started.md). To read real data use [Inspector with a Threads user token](mcp-inspector.md). No AI model is required for either path.

### Where is the URL for ChatGPT?

Version 0.1.0 uses local STDIO. The Inspector browser URL belongs to a local debugging tool. Never share it as an MCP endpoint. Streamable HTTP is [planned for v0.2.0](../IMPLEMENTATION_PLAN.md).

### Does the JAR need Maven or Python?

Java 21 and a local STDIO client are enough to use the [release JAR](installation.md). Python is needed for the optional launcher and the repository smoke tests. Inspector uses Node.js.

### Why does listing tools work while reads fail?

Discovery describes the local catalog. It does not check the user token, app permissions or network. Follow [troubleshooting](troubleshooting.md).

### Can I reply to a particular comment?

Yes. Find its ID with [conversation or replies](tools.md), confirm that exact comment and use the reply tool. Passing a thread ID to the standalone creation tool is rejected. Review [publishing](publishing.md) first.

### Can I export historical analytics or schedule a post?

The server returns available metrics on request and does not store history or queue jobs. See [limits](limitations.md).
