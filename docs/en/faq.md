# Frequently asked questions

[Documentation](../README.md) · [Русский](../ru/faq.md) · v0.12.0

## About the project

### What is Threads MCP?

The server connects [MCP clients](clients.md) to the official Threads API. You can read posts and conversations, search for posts and retrieve insights. The default configuration is read-only.

### When should I use MCP instead of calling the API directly?

If you use several clients, each can discover and call the same [tools](tools.md) without a separate Meta integration. For a one-time export, a script you write yourself or with Codex or Claude may be enough.

### How does Threads MCP compare with Apify and n8n?

Apify helps collect data from websites. n8n connects services into workflows. Threads MCP exposes Threads operations within the permissions of your token. It has no built-in Apify or n8n integration.

### How much does the server cost?

The server is free under the [MIT license](../../LICENSE). Your client, hosting provider or other services may charge separately.

## Installation and connections

### Can I try it without ChatGPT, an LLM or a Meta account?

Yes. Use the [first call](getting-started.md). To read real data use [Inspector with a Threads user token](mcp-inspector.md). No AI model is required for either path.

### How do I install the server? Do I need Maven or Python?

Install Java 21. Choose the [Desktop plugin](plugin-installation.md) for Codex or the [release JAR](installation.md) for another local STDIO client. Neither Maven nor Python is required to run the release JAR. The optional launcher and repository smoke tests use Python. Inspector uses Node.js.

### Should I use STDIO or Streamable HTTP?

Start with STDIO for local use. The client starts a process without opening an HTTP port. The optional [Streamable HTTP](streamable-http.md) profile listens on loopback and supports reads only.

### Where is the URL for ChatGPT?

The [local plugin](plugin-installation.md) in Codex runs without a URL. For a remote connection, use [OpenAI Tunnel](openai-tunnel.md) for a private test or configure [HTTPS and OAuth](http-deployment.md). The Inspector browser URL is local to Inspector.

## Accounts and permissions

### Do I need a Meta for Developers account?

To set up your own app, sign in to Meta for Developers, add your Threads profile as a tester and accept the invitation. Requests require a [Threads user token](meta-setup.md). An app ID or app secret alone will not work.

### When do I need App Review?

For personal testing, start in [development mode](meta-setup.md) with a tester profile. Before connecting users without an app role, check each permission in the Meta dashboard. You may need App Review and Advanced Access.

### Why does listing tools work while reads fail?

The tool list describes the local catalog. Starting Desktop can trigger owner and permission checks, but the list alone cannot confirm that a read will succeed. Follow [troubleshooting](troubleshooting.md).

### Does the server renew my token automatically?

The Desktop plugin enables shared token renewal automatically. The standalone JAR defaults to manual mode. To enable [automatic renewal](configuration.md#managed-tokens),
configure private file storage and both token management flags. Checks run only
while the server is running. An expired or revoked token requires reauthorization.

### How can I use multiple accounts?

Each process serves one account. Run separate instances with isolated settings and token stores for different profiles. [Shared STDIO](shared-stdio.md) lets several sessions use the same profile.

## Search and conversations

### Why do I only see my own posts in search?

Check which Meta app issued your token and whether Meta approved `threads_keyword_search` for that app. Until approval, [search](tools.md#threads_search_posts) covers only your own posts. Renewing a token that already has the grant cannot expand that scope.

### How many posts can I retrieve?

You can request 1 to 50 posts per page. The default is 25. Pass `nextCursor` as `after` with the same search criteria and stop when there is no cursor. Page size tells you neither the [Meta quota](limitations.md) nor how far back results go.

### How can I find client requests or job openings?

Try a [keyword or topic tag search](examples.md). For example, ask your client to find recent posts containing “looking for a designer” and show the links. Check the dates and original wording. Results are limited to posts your app can access.

### How can I tell whether a request is still open?

Read the author’s replies in the [conversation](tools.md#threads_get_conversation). A message such as “we’ve hired someone” can indicate a closed request. If replies are unavailable, the status is unknown. The server does not assign a status automatically.

## Publishing and replies

### Can I publish text and images?

Enable [text publishing](publishing.md) explicitly. [Desktop images](images.md) require additional settings and Facebook Page credentials. Image publishing starts in offline simulation mode. **Text posts and replies can still go live in this mode.**

### Can I reply to a particular comment?

Yes. Find its ID with [conversation or replies](tools.md), confirm that exact comment and use the reply tool. Passing a thread ID to the standalone creation tool is rejected. Review [publishing](publishing.md) first.

### Can I schedule a post or send bulk messages?

The server has no publishing queue or bulk messaging tool. In Desktop, check the account, target and text in the [confirmation form](publishing.md) before each send. If the outcome is uncertain, check Threads before trying again.

## Insights and reports

### Which metrics are available for accounts and posts?

With `threads_manage_insights` you can request [views, likes, replies, reposts and quotes](tools.md#threads_get_insights). Account insights also include link clicks. Individual post insights include shares.

### How can I see audience demographics and follower growth?

[Demographics](tools.md#threads_get_insights) require at least 100 followers. Choose one breakdown per request by country, city, age or gender. To measure growth, save the current `followers_count` and compare it with a later reading. The server stores no history.

### How can I get a weekly report?

Schedule a recurring task in your client or an external scheduler. The server must be reachable and the token valid when the task runs. Start with the [example insights prompts](examples.md).

## Development and plans

### Why Java and Spring AI?

The project uses Java 21 and Spring Boot to run and configure the server. Spring AI exposes tools over MCP. The server has no embedded language model. See the [architecture guide](../development/architecture.md).

### How is code quality checked?

In v0.12.0 Maven checks formatting, Java style and package dependencies. Protocol tests check which tools clients see in each mode. The [verification report](../development/v0.12.0-review.md) lists results and limitations.

### Can I use a hosted version without my own Meta app?

There is no public hosted service. Follow the [deployment guide](http-deployment.md) to run your own server with Docker, HTTPS and OAuth. Access to Threads data still requires Meta authorization.

### Will other social networks be supported?

The server targets Threads. The [roadmap](../ROADMAP.md) lists no release dates for Telegram, Instagram, Facebook or WhatsApp integrations.

## Source code and feedback

### Where can I find the source and documentation?

[GitHub](https://github.com/letenkov/threads-mcp-spring-ai) · [GitVerse mirror](https://gitverse.ru/letenkov/threads-mcp-spring-ai) · [Releases](https://github.com/letenkov/threads-mcp-spring-ai/releases) · [Documentation](../README.md) · [FAQ на русском](../ru/faq.md)

### How can I report a bug or suggest a change?

Open a [GitHub issue](https://github.com/letenkov/threads-mcp-spring-ai/issues) or submit a pull request. Include the version, environment and steps to reproduce. Remove tokens and personal data. Report security issues [privately](../../SECURITY.md).

### Can I discuss a custom business integration?

Yes. Describe your use case, existing systems and expected outcome to the author. Scope and terms are agreed separately. Keep sensitive business details out of public discussions.
