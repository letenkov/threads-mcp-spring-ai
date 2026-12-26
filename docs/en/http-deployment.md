# Deploy Streamable HTTP for a single owner

[Documentation](../README.md) · [Русский](../ru/http-deployment.md) · v0.7.0

[Settings and commands](streamable-http.md)

Use an isolated test environment for v0.7.0. Before production, resolve
the [remaining review findings in Russian](../development/v0.2.0-review.md). Local STDIO needs no proxy.
If an authorized request returns 400, check that the proxy forwards a single
`MCP-Protocol-Version` header with the negotiated version.

## 1. Prepare the host

Run one instance of the source-built JAR on Java 21. [Building and testing](../development/building.md)
also requires JDK 21, Maven Wrapper and Python 3. For public access, configure a domain
and HTTPS with a trusted certificate. Keep port 8080 private. The proxy must share
the server's loopback interface. Separate containers normally have different loopbacks.

## 2. Configure access

Choose a stable URL such as `https://mcp.example.org/mcp`. Replace the domain.
Configure Authorization Code with PKCE S256 at a [compatible OAuth provider](https://developers.openai.com/plugins/build/auth)
and allow only the owner to sign in.

| Environment variable | Source |
|---|---|
| `THREADS_HTTP_ISSUER` | Exact metadata issuer matching the access token's iss |
| `THREADS_HTTP_JWKS` | Public HTTPS jwks_uri of that issuer |
| `THREADS_HTTP_RESOURCE` | Full URL including /mcp, listed in the token's aud |
| `THREADS_HTTP_SUBJECT` | Owner's stable OAuth sub. Configure the Threads ID separately |
| `THREADS_HTTP_ORIGIN` | Optional. Set one exact trusted HTTPS origin only if the client sends Origin |

Require an RS256 JWT access token with an expiration and the `threads.read` scope.
Configure client registration. For manual registration, copy the exact redirect URI
from ChatGPT to the OAuth client allowlist. Leave Meta callbacks unchanged.

## 3. Start locally without Threads data

Follow the [startup instructions](streamable-http.md#start-the-server) in a process
without a Threads token. Keep writes disabled. Expect metadata to return 200 and
unauthenticated requests to /mcp to return 401. Resolve local errors before proceeding.

## 4. Configure the proxy

Example for a dedicated NGINX HTTPS host with TLS already configured.
Adjust the sample limits. This configuration has not been tested on the operator's host.

```nginx
# http
limit_req_zone $binary_remote_addr zone=threads_mcp:1m rate=10r/s;

# server (TLS)
location ~ ^/(mcp|\.well-known/oauth-protected-resource/mcp)$ {
    limit_req zone=threads_mcp burst=20 nodelay;
    limit_req_status 429;
    client_max_body_size 64k;
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 16m;
    proxy_next_upstream off;
    access_log off;
}
```

Preserve Authorization, Origin, Accept, MCP-Protocol-Version and Mcp-Session-Id.
Keep secrets, bodies and session IDs out of logs at every layer.
Run `nginx -t` before applying changes. See NGINX documentation on
[proxying](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)
and [request limits](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html).

## 5. Verify and roll back

1. [Check the public endpoint](streamable-http.md#check-the-connection-before-using-chatgpt).
   Confirm the metadata does not include 127.0.0.1 and the proxy preserves WWW-Authenticate.
2. Test sign-in with Inspector and separately with [ChatGPT](https://developers.openai.com/plugins/deploy/connect-chatgpt).
   Confirm eight read tools in each client. Without a Threads token, a profile call should return
   the tool error `NOT_AUTHORIZED`.
3. With owner consent, supply `THREADS_ACCESS_TOKEN` through the server environment and set
   the verified `THREADS_USER_ID`. Restart, reconnect and check the profile. The client
   will receive the tool results.
4. To roll back, disable the HTTPS route, revoke OAuth access and stop the HTTP process.
   Run the JAR without an active Spring profile and list tools over STDIO.
