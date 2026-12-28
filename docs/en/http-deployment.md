# Deploy Streamable HTTP for a single owner

[Documentation](../README.md) · [Русский](../ru/http-deployment.md) · v0.10.0

[Settings and commands](streamable-http.md)

Local STDIO needs no proxy. Sections 1–5 cover the standalone v0.10.0 JAR.

## GHCR

The pinned image below predates the quota controls in 0.10.0. Use the 0.10.0 JAR or build from the matching source to enable them.

The GitHub Container Registry (GHCR) image for Linux AMD64 and ARM64 includes Java. The host needs Bash, Docker
and Compose with `!reset` support. You can skip Maven. Use `0.9.0` for the
exact version or `0.9` to follow the newest published patch in the series.
The commands below pin the digest of 0.9.0 for a reproducible installation.

### Test without a Meta token

Extract the [tested repository snapshot](https://github.com/letenkov/threads-mcp-spring-ai/archive/21a87913f04102f46a670fa8cf86c910ea0474e7.zip) and open its root in Bash.
The `deploy/http/compose.image.yaml` file was added after the `v0.9.0` source
release. The plugin ZIP does not include Compose files.

```bash
export HTTP_IMAGE_DIGEST=sha256:7256ab7ace8b2ef57429db9539d2ac6ac311b26199d7707e0b53880ca14a066d
bash deploy/http/check.sh "ghcr.io/letenkov/threads-mcp@$HTTP_IMAGE_DIGEST"
```

The script pulls the image and starts it without publishing ports. Expect
`metadata 200, challenge 401` before and after restart. Two `PASS rejected`
lines confirm that the server rejected invalid settings. The script removes
the temporary containers.

### Start with HTTPS

In the same Bash session, run `mkdir -p "$HOME/threads/tls"`. Keep these files outside the repository.

1. Copy the [settings example](../../deploy/http/http.example.properties) to
   `$HOME/threads/http.properties`. Set the properties using section 2. Grant
   UID 10001 read access. Omit the Meta token on the first run.
2. Copy [nginx.conf](../../deploy/http/nginx.conf) to `$HOME/threads/nginx.conf`.
   Replace `mcp.example.org` with your domain. Place `fullchain.pem` and `privkey.pem`
   in `$HOME/threads/tls`. Grant UID 101 read access to the configuration and TLS files.
   Restrict access to the private key and server settings.

```bash
export HTTP_SETTINGS_FILE="$HOME/threads/http.properties"
export TLS_DIR="$HOME/threads/tls" HTTPS_PORT=18443
export NGINX_CONFIG="$HOME/threads/nginx.conf"
dc=(docker compose --env-file /dev/null -p threads-ghcr
    -f deploy/http/compose.yaml -f deploy/http/compose.image.yaml
    -f deploy/http/compose.https.yaml)
"${dc[@]}" up -d --no-build --pull always --wait --wait-timeout 90
"${dc[@]}" ps
```

The HTTPS listener is local to the host. Substitute the domain on your trusted
certificate. Expect 200 for metadata and 401 for an unauthenticated request.

```bash
domain=mcp.example.org
for path in /.well-known/oauth-protected-resource/mcp /mcp; do
  curl -q --noproxy '*' --connect-to "$domain:443:127.0.0.1:$HTTPS_PORT" \
    -sS -o /dev/null -w "%{http_code} $path\n" "https://$domain$path"
done
```

For ChatGPT Web, route public HTTPS on port 443 to this local listener.
After checking OAuth, add `threads.api.access-token` and `threads.api.expected-user-id`
to the private settings file. Recreate both containers with
`"${dc[@]}" up -d --force-recreate --no-build --wait`. Reconnect and call
`threads_get_profile`. Stop the project with `"${dc[@]}" down`.
[Image verification results](../development/v0.9.0-review.md#ghcr).

## Test a source build

From the repository root with JDK 21, Docker Compose, Node.js 22+, Python 3, OpenSSL and awk, run

```bash
./mvnw -B --no-transfer-progress clean verify
bash deploy/http/check.sh
node deploy/http/check-https.mjs
```

The scripts start temporary containers and check HTTPS with test keys and no Meta token.
The [Compose proxy](../../deploy/http/nginx.conf) shares a budget of 20 requests per
second and eight active connections across clients. The standalone example
in section 4 limits requests per IP address.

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

## 6. Update and recover a Compose test deployment

The local rehearsal uses no Meta token. The fallback below uses the previous v0.8.2 JAR over STDIO.

### Before updating

- Record the working release, Java and NGINX image IDs, Compose project name
  and file paths. Keep the approved configuration, the v0.8.2 JAR and its
  trusted checksum. Build the candidate under a different project name.
- Keep the current owner settings file and TLS directory outside both release
  trees. Retain their paths and use current keys and tokens on rollback.
  Keep Desktop storage separate.
- Verify independent access to the host console. Schedule downtime. Stop the
  old process before starting the new one. Only one process may own the file.

### Switch versions and roll back

Set the environment variables from the [Compose instructions](../../deploy/http/README.md).
In Bash, use separate project names and file paths for each version. Replace
the examples with your own paths and the actual running project name for `old`.
Both projects use the same current owner settings. This example assumes each
release has its own approved `nginx.conf` next to the Compose files.

Before building, place the verified JAR in `target/` in each release tree.
Use absolute paths to the current private Spring properties file and TLS
directory. The latter must contain `fullchain.pem` and `privkey.pem`.
Keep the existing loopback port. The example uses 18443. If you have a
custom proxy configuration, preserve its approved path for each version
instead of unsetting `NGINX_CONFIG`.

```bash
export HTTP_SETTINGS_FILE=/srv/private/http.properties
export TLS_DIR=/srv/private/tls
export HTTPS_PORT=18443
old=(docker compose --env-file /dev/null -p threads-https -f /srv/old/deploy/http/compose.yaml -f /srv/old/deploy/http/compose.https.yaml)
new=(docker compose --env-file /dev/null -p threads-next -f /srv/new/deploy/http/compose.yaml -f /srv/new/deploy/http/compose.https.yaml)
unset NGINX_CONFIG
"${old[@]}" images
"${new[@]}" build mcp && "${new[@]}" pull proxy
```

Once preparation succeeds, close external access. Keep the images and volumes.
Stop the old pair before starting the candidate.

```bash
"${old[@]}" down && "${new[@]}" up -d --no-build --pull never --wait --wait-timeout 90
```

Check the certificate, resource URL, 401 challenge and owner access. Start a
fresh session and check all eight read tools. If any check fails, record the
time and restore the previous pair without rebuilding.

```bash
"${new[@]}" down && "${old[@]}" up -d --no-build --pull never --wait --wait-timeout 90
"${old[@]}" images
```

Compare the image IDs and repeat the checks. The old session is lost. Aim to
restore access within 30 minutes while preserving the approved configuration.
Keep external access closed on failure. For an emergency shutdown, run
`"${old[@]}" stop proxy` or `"${new[@]}" stop proxy` for the active project.
Verify disconnection from the client. Revoke access at the provider if you
suspect a credential leak.

### First installation without a previous image

Stop the new pair and keep HTTPS closed. Verify the saved JAR against its
trusted checksum. From the project root, check STDIO.

```bash
python3 -B scripts/smoke_stdio.py /srv/backup/threads-mcp-spring-ai.jar --read-only-version 0.8.2
```

This starts the JAR without a Meta token, verifies the catalog, expects
`NOT_AUTHORIZED` for the profile and exits. Select the saved JAR in the
owner's local STDIO client to continue working. HTTPS stays offline.
