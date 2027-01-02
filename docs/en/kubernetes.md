# Threads MCP on Minikube

[Русский](../ru/kubernetes.md) · [Plan and results](../development/v0.18.0-plan.md) · [ADR 017](../development/adr/017-kubernetes-deployment.md)

One replica serves eight read-only tools. The internal ClusterIP Service
forwards TLS on 443 to nginx on 8443. Only discovery and `/mcp` reach Java
on `127.0.0.1:8080`. There is no Ingress, NodePort or external metrics route.
The base includes neither a metrics agent nor test credentials.

## Helm

Use Helm 3 in a dedicated namespace. Do not mix kubectl and Helm installations there. Chart 0.19.0 pins HTTP image 0.17.1 by digest.

`ghcr.io/letenkov/threads-mcp:0.17.1@sha256:5fee7354bd383f9582e2e8962b97a841c163b1601e2ce561535141d9f1b6f352`

Check your kubectl context. Create namespace `threads-lab` and both [required Secrets](../../deploy/helm/threads-mcp/README.md#configuration) there. Copy [values.yaml](../../deploy/helm/threads-mcp/values.yaml) to `lab.yaml`. Replace the host, issuer, JWKS URL, subject and Secret names. Keep credentials out of Helm values and command arguments. Pull the archive without login and compare the checksum before installation.

```bash
helm pull oci://ghcr.io/letenkov/charts/threads-mcp --version 0.19.0
echo "4b0cbb61b92552c6767dc18f443b08e1681c9943271e556fc06d2c2c94bfb427  threads-mcp-0.19.0.tgz" | shasum -a 256 -c -
```

Install only after the checksum passes.

```bash
helm install threads-mcp ./threads-mcp-0.19.0.tgz -n threads-lab -f lab.yaml --wait
helm status threads-mcp -n threads-lab
```

For rotation, create a new Secret, change its name in `lab.yaml` and keep the previous Secret for rollback. Expect downtime while the single Pod restarts.

```bash
helm upgrade threads-mcp ./threads-mcp-0.19.0.tgz -n threads-lab -f lab.yaml --wait
helm history threads-mcp -n threads-lab
```

To restore the initial configuration, first verify that revision 1 is the desired revision.

```bash
helm rollback threads-mcp 1 -n threads-lab --wait
```

To remove the release, run `helm uninstall threads-mcp -n threads-lab --wait`. External Secrets remain. See the [lab results](../development/v0.19.0-plan.md).

## Reproduce the synthetic test

Use a dedicated local Docker Desktop cluster. Install Minikube, kubectl with
Kustomize, Python 3.10+, Node.js 20+, JDK 21 (keytool) and OpenSSL 3.
Only use a trusted checkout and an empty lab. Image pulls require registry
access. Allow several minutes for downloads and alert transitions.

From the repository root in a separate shell, create the profile once.
Check that both the profile name and kubeconfig path are unused first.
For an existing lab skip `minikube start`.

```bash
export KUBECONFIG="$HOME/.kube/threads-mcp-lab.config"
minikube start -p threads-mcp-lab --driver=docker --cpus=2 --memory=4096 \
  --cni=calico --keep-context --wait=all --wait-timeout=8m
kubectl --context threads-mcp-lab get nodes
# macOS with Homebrew OpenSSL
export OPENSSL="$(brew --prefix openssl@3)/bin/openssl"
python3 -Bu deploy/kubernetes/lab/verify.py
```

For the local chart, install Helm 3 and replace the last Python command with
`python3 -Bu deploy/kubernetes/lab/verify_helm.py`. The [Helm check](../../deploy/kubernetes/lab/verify_helm.py)
packages the chart, runs `helm install`, restarts the Deployment, then runs
`helm upgrade` with a different settings Secret and rotates the metrics key.
It verifies revision 2, rolls back to revision 1 as revision 3 and checks recovery
before `helm uninstall`. The lab adds its fixture and monitoring configuration
through a temporary post-renderer. The image stays fixed throughout.
This test uses a local archive. Registry installation is a separate check.

On Linux use `openssl` from PATH instead of exporting OPENSSL.
The [runner](../../deploy/kubernetes/lab/run.py) pins the kubeconfig and context shown above. It
creates a fresh `threads-check-…` namespace and generates temporary TLS,
JWT and metrics keys. A client must reach the HTTPS fixture before
NetworkPolicy and time out afterwards. The lab restricts server egress
to the fixture and the mTLS receiver. Only the temporary overlay maps Graph
and the JWKS host to the fixture and trusts its CA. Never copy those
overrides to a real installation. Use no personal tokens.

The [checks](../../deploy/kubernetes/lab/verify.py) run on installation, restart, a configuration
upgrade that rotates the metrics credential, and rollback. The image stays
fixed. Expect one ready replica, three passing Java probes, HTTPS discovery
200, public metrics 404, missing or wrong-audience JWT 401 and wrong owner
or scope 403. Rejected calls must leave the Graph log unchanged. A valid
session lists eight tools and reads one synthetic profile. The script samples
discovery during replacement. This estimates downtime, not a service guarantee.

Prometheus Agent reads loopback metrics and sends them via mTLS to a
separate Pod. Its receiver and Grafana listen on loopback there. Expect
a fresh `up=1` and 21 successful queries across 18 panels. Some series
need more samples. With a wrong credential expect `up=0`. With no application
Pod expect an absent series. The lab shortens the receiver lookback to 30s.
Both scenarios must trigger `ThreadsScrapeUnavailable` and clear on recovery.
A simulated Graph 503 must produce a tool error in a new process.

The runner requests deletion of its namespace on exit. If interrupted,
verify the exact namespace printed at startup before deleting it manually.

```bash
kubectl --context threads-mcp-lab get namespaces
# Only if the test namespace still exists and is not terminating
kubectl --context threads-mcp-lab delete namespace "$TEST_NAMESPACE"
minikube stop -p threads-mcp-lab
```

## Configure the base separately

Use a private working copy. Set issuer, JWKS endpoint, resource, subject and
probe hostname in [http.env](../../deploy/kubernetes/http.env). Match the nginx [server name](../../deploy/kubernetes/nginx.conf),
certificate SAN, client hostname and resource URL. Configure internal DNS
for the Service. See [HTTP settings](http-deployment.md).
Use a new namespace in your intended context. Provision four private files
outside the checkout. The settings file contains `threads.api.access-token`
and `threads.api.expected-user-id`. The TLS secret needs the server chain,
private key and a public CA bundle for the probe. Never commit generated Secrets.

```bash
kubectl --context "$CTX" -n "$NS" create secret generic threads-settings \
  --from-file=http.properties="$PRIVATE/http.properties"
kubectl --context "$CTX" -n "$NS" create secret generic threads-tls \
  --from-file=fullchain.pem="$PRIVATE/fullchain.pem" --from-file=privkey.pem="$PRIVATE/privkey.pem" \
  --from-file=ca.pem="$PRIVATE/ca.pem"
kubectl --context "$CTX" -n "$NS" apply -k deploy/kubernetes
kubectl --context "$CTX" -n "$NS" rollout status deployment/threads-mcp
```

`Recreate` stops the old Pod before starting its replacement during a rollout.
Expect downtime and lost sessions, in-memory quotas and loop counters. Restart
after changing Secret contents. Rollout undo restores the Pod template only.
Keep earlier ConfigMaps and versioned Secrets for rollback. To remove the
base, use `kubectl --context "$CTX" -n "$NS" delete -k deploy/kubernetes`
with the same inputs. Separately remove only the Secrets and old generated
ConfigMaps you own. No HA, live Meta access or load capacity was tested.

## Manual lifecycle check

Use only a disposable base installation. Save the original revision.
The update below changes the Java CPU limit on the same image. Wait for
each rollout before continuing. Inspect the revision and readiness after
each step. The automated lab instead rotates versioned metrics keys.

```bash
labctl() { kubectl --context "$CTX" -n "$NS" "$@"; }
check_rollout() {
  labctl rollout status deployment/threads-mcp --timeout=120s &&
  labctl get pods -l app=threads-mcp &&
  labctl rollout history deployment/threads-mcp
}
check_rollout
revision=$(labctl get deployment threads-mcp -o jsonpath='{.metadata.annotations.deployment\.kubernetes\.io/revision}')
labctl rollout restart deployment/threads-mcp && check_rollout
labctl set resources deployment/threads-mcp -c mcp --limits=cpu=900m && check_rollout
labctl rollout undo deployment/threads-mcp --to-revision="$revision" && check_rollout
```

Expect one Running Pod with 2/2 containers ready after each operation.
Stop on any failure. The original CPU limit should be restored to one core.
