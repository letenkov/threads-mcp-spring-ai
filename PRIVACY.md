# Threads MCP Spring AI privacy policy

English · [Русский](PRIVACY.ru.md) · Updated 30 December 2026

This policy covers the server and Desktop plugin you run. The server has no built-in language model or usage telemetry. It contacts Meta to work with your account. Your MCP client can send tool inputs and results to its AI provider and keep them in chat history. Check the client's settings before sharing private content.

## Who sees what

| Mode | Data flow |
|---|---|
| Standalone STDIO | A local client starts the server and communicates over standard input and output. There is no listening web port. Access defaults to reading. If you enable writes, a single tool call can publish text or a reply. The client must obtain consent. |
| Desktop plugin | Uses local STDIO. Starting the plugin for tool discovery can trigger a Meta account check during setup. Posting and replies require enabling the corresponding settings and confirmation in Desktop. Reply confirmation can show another person's username and comment. Images require separate settings. |
| [Streamable HTTP](docs/en/streamable-http.md) | Read-only. The server validates a client bearer token, including issuer, audience, owner and scope, using public keys fetched from the configured issuer's key endpoint. This token is separate from Meta credentials. Sessions expire after 15 minutes of inactivity. A proxy or tunnel terminating TLS can see requests and responses. Check its operator's retention policy. |

For reads, the server sends the required identifiers, filters and credentials to the Threads API. For search, Meta receives the search term or topic tag. Results can include profile details, public posts, mentions of the connected account, other people's replies, timestamps, links, media references and insights. The server returns them to the requesting client. For [text publishing](docs/en/publishing.md), Meta receives the text and, for replies, the target ID. Treat content returned by other users as untrusted.

For insights, Meta receives the metrics and any requested time bounds, post ID or audience dimension. The client may receive aggregate values by country, city, age or gender and full link URLs including query parameters. Parameters can contain identifiers. The server does not visit these links or maintain an insights history. Review URLs and remove private information before sharing reports.

## Country trends and profiles

If you enable [trends](docs/en/configuration.md#trending-topics), the server reads a separate
app token from disk at startup. Meta receives the country code and app token for the list.
When an owner ID is set, a separate profile check uses the user token. The client can store
or forward the returned topics. Review the data restrictions before enabling the tool.
To remove local data, stop the process and delete the unwanted profile files. Remove the
app file separately after checking whether another profile uses it.

## Images in Desktop

- **Preview** shares a prepared PNG, full local path, dimensions, byte count, caption if present, configured account and Page IDs and draft ID with Desktop. The IDs alone do not prove ownership. The single-use draft is valid in memory for up to five minutes. The client may retain the preview longer. Preview alone does not upload the image to Meta.
- **Simulation** runs the image workflow locally. Other operations, including token renewal and enabled text publishing, can still contact Meta. The separate live connection check queries Threads and Facebook identities without uploading an image.
- **Live publishing** uploads a temporary unpublished photo to the configured Facebook Page. Facebook may transcode it. Anyone with the CDN link may be able to retrieve it. Threads receives the link and optional caption. After verifying the post, the server requests deletion of the temporary photo and checks the post again. Failures can leave a copy or make deletion uncertain. Even a successful deletion response cannot guarantee removal from caches or other people's devices. The Threads post remains.

## Credentials and local records

[Authorize access through Meta](docs/en/meta-setup.md). Never paste secrets into chat or tool arguments. The standalone JAR normally takes a token from the process environment. An optional short-token exchange sends the app secret to Meta. An existing long-lived token needs no app secret. Managed renewal can contact Meta and update local state while the server runs, even in read-only mode.

Desktop uses a private directory, `~/.threads-mcp` (0700), and private files (0600). These permissions restrict access. The server does not encrypt these files.

| File | Contents |
|---|---|
| `config.properties` | Threads user ID and settings. Successful first import removes the initial token from this file. |
| `token.json` | Threads token, available scope and expiry information, renewal state. Standalone managed storage can use a different [configured path](docs/en/configuration.md). |
| `images.properties` | Media directory, image settings and, for live use, Facebook Page ID and Page token. Rotate that token manually. |
| `publish.json`, `image-publication.json`, `image-simulation.json` | Desktop operation IDs, timestamps, states, fingerprints and available object IDs. Simulation uses synthetic IDs. Journals omit raw text, images and tokens. Fingerprints can reveal whether a guessed input matches. |

Configuration, token files and locks can persist after shutdown. Completed operations block duplicates for 24 hours. Old entries can remain on disk until a later journal update. Unresolved entries can block indefinitely. The server writes diagnostics to stderr and limits error details to avoid exposing secrets and raw upstream responses. Clients, launchers and proxies may capture additional data. Redact credentials, IDs, paths, private content and CDN links before sharing logs.

## Removing data

1. Check uncertain operations in Threads and Facebook first. Follow the [image recovery guide](docs/en/images.md) and [troubleshooting guide](docs/en/troubleshooting.md). Deleting journals removes duplicate protection.
2. Disable the integration and stop all sessions sharing the store. Remove its configuration, tokens, journals and associated lock files, including any custom store. Check environment files, secret managers, logs and backups separately. The original image stays on your computer.
3. Revoke Meta access and any HTTP client authorization with their providers. Manage remote posts and remaining photos in Threads and Facebook. Clear chats with your client provider. Local deletion does not perform these actions or set remote retention periods.

For a hosted setup, contact its operator about stored data. Report suspected leaks privately using [SECURITY.md](SECURITY.md).
