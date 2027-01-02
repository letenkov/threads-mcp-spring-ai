# Threads MCP for Minikube

This chart packages the read-only HTTP deployment. Chart version 0.19.0
uses the same digest-pinned application image as the kubectl baseline, 0.17.1.
The chart version follows the planned release. No OCI package is required for local checks.

## Render locally

From the repository root, run these checks with Helm, kubectl and Python 3.
They do not require a cluster, credentials or a running server.

```bash
python3 -B deploy/helm/check.py
helm template threads-mcp deploy/helm/threads-mcp --set http.host=lab.example.org
```

## Configuration

Use a dedicated namespace for one installation. Resource names and selectors
match the kubectl baseline. Installing both into the same namespace causes
ownership conflicts. The single replica uses Recreate. Plan for downtime
and loss of in-memory sessions, quota counters and loop history during replacement.

| Value | Meaning |
| --- | --- |
| `replicaCount` | Only 1 is supported. |
| `image`, `proxyImage` | Full references to the Threads MCP and nginx images, pinned by SHA-256 digest. |
| `http.host` | DNS name in the TLS certificate. Sets nginx server name, probe host and the HTTPS resource URL ending in /mcp. |
| `http.issuer`, `http.jwks`, `http.subject` | HTTPS issuer, public key endpoint and allowed owner subject. Replace the example values. |
| `existingSecrets.settings` | Existing Secret with the file `http.properties` containing `threads.api.access-token` and `threads.api.expected-user-id`. |
| `existingSecrets.tls` | Separate Secret with `fullchain.pem`, `privkey.pem` and `ca.pem`. |
| `resources.mcp`, `resources.proxy` | Requests and limits for both containers. Use positive strings for CPU (whole cores or millicores) and memory (Ki, Mi or Gi). |

Provision both Secrets outside Helm. Keep credentials out of values, command
arguments and the chart directory. Helm stores the configuration in release history.
Use versioned Secret names to trigger replacement and retain previous Secrets for
rollback. Updating Secret contents under an unchanged name does not trigger a restart.

Only HTTPS is exposed through ClusterIP. Java listens on loopback. The base chart
does not install a metrics collector or expose a metrics route. Cluster lifecycle
and alert checks are separate from local rendering.
