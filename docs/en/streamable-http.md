# Streamable HTTP

[Documentation](../README.md) · [Русский](../ru/streamable-http.md) · v0.16.0

[Deploy behind an HTTPS proxy](http-deployment.md) · [Verification report](../development/v0.16.0-review.md) · [HTTP review in Russian](../development/v0.2.0-review.md)

[Test in ChatGPT through OpenAI Tunnel](openai-tunnel.md)

Use the [v0.16.0 JAR](installation.md) or build from source with JDK 21.
In v0.16.0, HTTP exposes the eight [read tools](tools.md) for a single owner. In [earlier deployment checks](../development/v0.9.0-review.md), ChatGPT retrieved Threads
data through OpenAI Tunnel using a locally issued JWT. On a separate Ubuntu host, the owner signed in through Auth0 and used all eight read tools in ChatGPT Web in Chrome.

Review [search and mentions permissions](meta-setup.md) before granting HTTP access.

## Test without accounts

Run in Bash from the repository root. No tokens, identity provider or Meta calls are required.

```bash
./mvnw -B --no-transfer-progress -Dtest=HttpTransportTest clean test
```

On macOS and Linux, expect 19 passing tests, including managed token renewal. The suite starts Tomcat on a temporary loopback port,
uses locally signed test JWTs, lists tools, reads a fixture profile and closes
the sessions. It checks access denials and configuration errors.

## Start the server

[Download the JAR](installation.md) or [build it](../development/building.md). Replace all example values below.
Use an OAuth provider supporting the [ChatGPT authorization flow](https://developers.openai.com/plugins/build/auth)
and RS256 JWT access tokens. The provider handles sign-in and client registration.
Set the exact issuer, its public JWKS URL, the public MCP URL as audience and the
owner's stable subject. Require the scope `threads.read` and an expiration time.
These credentials are separate from the [Threads user token](meta-setup.md).
For live reads, supply `THREADS_ACCESS_TOKEN` in manual mode or configure
[managed tokens](configuration.md#managed-tokens) in the Java process environment.
Stop any STDIO process using the same store first. Never send the Threads
token to the MCP client. The JAR ignores `.env`.

```bash
export THREADS_HTTP_ISSUER=https://issuer.example.org
export THREADS_HTTP_JWKS=https://issuer.example.org/keys
export THREADS_HTTP_RESOURCE=https://mcp.example.org/mcp
export THREADS_HTTP_SUBJECT=example-owner
export THREADS_WRITE_ENABLED=false
java -jar target/threads-mcp-spring-ai.jar --spring.profiles.active=streamable-http
```

In another terminal, check the metadata and the authentication challenge.

```bash
curl -i http://127.0.0.1:8080/.well-known/oauth-protected-resource/mcp
curl -i http://127.0.0.1:8080/mcp
```

Expect HTTP 200 with the public resource URL, then 401 with `WWW-Authenticate`.
An invalid token returns 401. A different owner, missing scope or disallowed
Origin returns 403. Without `THREADS_HTTP_ORIGIN`, only requests with no Origin
are accepted. Set one exact HTTPS origin without a trailing slash if needed.
Authentication remains mandatory on /mcp. Writes and bootstrap ping prevent HTTP startup.

## Connect a client

1. Place an HTTPS reverse proxy on the same host. Forward /mcp and the metadata
   path above to 127.0.0.1:8080. Keep Authorization, Origin, MCP headers and SSE
   streams intact. Disable response buffering, limit body size and request rate,
   and keep tokens, session IDs and bodies out of logs. Do not expose the HTTP port.
2. Use Inspector with Streamable HTTP and the public resource URL. Authenticate
   with the OAuth provider. Check the tool list for your build and verify the profile before sharing data.
3. Follow [Connect to ChatGPT](https://developers.openai.com/plugins/deploy/connect-chatgpt)
   if your workspace permits it. Use the same HTTPS URL and OAuth. Results are sent
   to ChatGPT. Never paste secrets into chat. Reinitialize after a session expires
   (15 minutes idle, up to 32 sessions per process). Keep one server instance.
4. To stop, disable the proxy route and stop the process. Start without the profile
   to return to STDIO. Clear any active Spring profile in the environment first.

## Check the connection before using ChatGPT

After configuring HTTPS, open a second Bash terminal and substitute your domain.
Neither request requires credentials or calls a Threads tool.

```bash
base=https://mcp.example.org
curl -sS -i --max-time 10 "$base/.well-known/oauth-protected-resource/mcp"
curl -sS -i --max-time 10 "$base/mcp"
```

1. Expect 200 on the first request. Check that `resource` exactly matches
   `THREADS_HTTP_RESOURCE` and that `authorization_servers` includes `THREADS_HTTP_ISSUER`.
   Expect 401 on the second request with `WWW-Authenticate` pointing to the first URL
   via `resource_metadata`. If you see a redirect to an HTML login page, check that
   the proxy forwards the request to the application.
2. Confirm Authorization Code with PKCE S256 support at the OAuth provider.
   Issue an access token with `aud` matching the public URL including /mcp,
   `sub` matching `THREADS_HTTP_SUBJECT` and the `threads.read` scope.
   Match `iss` exactly, including any trailing slash.
3. Open [ChatGPT Plugins](https://chatgpt.com/plugins) and select **+ → Add custom MCP server**.
   Enter **Threads MCP**, the public HTTPS URL including /mcp and OAuth.
   For manual client registration, copy the exact redirect URI from the connection
   settings into the MCP OAuth provider's allowlist. Leave Meta app callbacks unchanged.
4. After sign-in, confirm eight read tools. To test without account data, leave
   `THREADS_ACCESS_TOKEN` empty and ask ChatGPT to call only `threads_get_profile`.
   Expect the tool error `NOT_AUTHORIZED`. An HTTP 401 instead indicates an MCP
   authentication problem. Keep the real account token unset until discovery is verified.

## Optional Prometheus export in the development build

This feature is absent from the v0.16.0 download. For a source build, add these
properties to the existing private HTTP settings file and restart the process.

~~~properties
threads.metrics.enabled=true
threads.metrics.token-file=/absolute/private/metrics.token
~~~

The snapshot includes English HELP, process CPU, committed virtual memory, JVM heap,
threads, uptime and GC totals. Virtual memory does not measure resident memory.
For a managed token with a known expiry outside shared mode,
`threads_token_expires_in_seconds` reports remaining seconds. A missing series
means the lifetime is unavailable.

Use a dedicated random 32-byte value encoded as unpadded Base64URL (43 characters,
optional final LF). Store it outside the checkout in a private local directory.
Use an absolute physical path to a regular file owned by the service user, mode
0400 or 0600, without links. The server stops on invalid configuration.
Never reuse the Threads token or MCP JWT.

Configure the collector on the same host to read `GET http://127.0.0.1:8080/internal/metrics`.
Use [Prometheus file credentials](https://prometheus.io/docs/prometheus/latest/configuration/configuration/)
with a private copy of the same secret. Keep this route off the public proxy.
Restart after changing the secret. To disable export, remove both settings and
restart. STDIO opens no listener. See [ADR 016](../development/adr/016-http-metrics.md).

The [Grafana dashboard and three Prometheus rules](../../deploy/monitoring/README.md) use the job `threads-lab`. Change the selectors to `threads-mcp` for the example below.

~~~yaml
scrape_configs:
  - job_name: threads-mcp
    metrics_path: /internal/metrics
    follow_redirects: false
    authorization:
      type: Bearer
      credentials_file: /absolute/collector/metrics.token
    static_configs:
      - targets: ["127.0.0.1:8080"]
~~~
