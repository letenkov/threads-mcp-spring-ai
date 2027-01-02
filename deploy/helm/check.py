"""Offline chart checks. Requires helm, kubectl and the Python standard library."""
from difflib import unified_diff
from pathlib import Path
import re
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parent
CHART = ROOT / "threads-mcp"
BASE = ROOT.parent / "kubernetes"


def output(*args):
    return subprocess.check_output(args, text=True)


def render(chart, *args):
    return output("helm", "template", "threads-mcp", chart, *args)


def compare_manifests(directory, rendered):
    # Use the same YAML serializer on both sides, without contacting a cluster.
    (directory / "chart.yaml").write_text(rendered)
    (directory / "kustomization.yaml").write_text("resources: [chart.yaml]\n")
    actual = output("kubectl", "kustomize", directory)
    expected = output("kubectl", "kustomize", BASE)

    # Kustomize hashes ConfigMap names. Helm rolls the Pod via a checksum instead.
    for name in ("threads-http", "threads-checks", "threads-proxy"):
        names = set(re.findall(rf"\b{name}-[a-z0-9]{{10}}\b", expected))
        if len(names) != 1:
            raise ValueError(f"Expected one generated ConfigMap for {name}")
        expected = expected.replace(names.pop(), name)
    actual, count = re.subn(
        r'(?m)^      annotations:\n        checksum/config: "?[a-f0-9]{64}"?\n', "", actual)
    if count != 1:
        raise ValueError("Expected one Pod configuration checksum")
    if actual != expected:
        raise ValueError("Chart drift:\n" + "".join(unified_diff(
            expected.splitlines(True), actual.splitlines(True), "kubectl", "helm")))


def check_overrides(defaults):
    changed = render(CHART, "--set", "http.host=lab.example.org",
                     "--set", "existingSecrets.settings=settings-v2,existingSecrets.tls=tls-v2",
                     "--set", "resources.mcp.requests.cpu=300m,resources.proxy.limits.memory=80Mi")
    for value in ("https://lab.example.org/mcp", 'PROBE_HOST: "lab.example.org"',
                  "server_name lab.example.org;", '"settings-v2"', '"tls-v2"', "300m", "80Mi"):
        if value not in changed:
            raise ValueError(f"Missing rendered override: {value}")
    checksum = re.compile(r'checksum/config: "([0-9a-f]{64})"')
    if checksum.search(defaults)[1] == checksum.search(changed)[1]:
        raise ValueError("Configuration change did not update Pod checksum")


def check_invalid_values():
    invalid = (
        "replicaCount=2", "replicaCount=0", "image=ghcr.io/letenkov/threads-mcp:0.18.0",
        "proxyImage=docker.io/library/nginx", "http.host=bad;directive", "http.issuer=http://issuer.example.org",
        "http.jwks=https://user:pass@issuer.example.org/keys", "http.subject=",
        "existingSecrets.tls=threads-settings", "existingSecrets.settings=bad/name",
        "existingSecrets.token=fixture", "http.accessToken=fixture", "resources.mcp.requests.cpu=0m",
        "resources.proxy.limits.memory=0Mi", "extraEnv=fixture",
    )
    for setting in invalid:
        result = subprocess.run(["helm", "template", "threads-mcp", CHART, "--set", setting],
                                capture_output=True, text=True)
        if not result.returncode or not any(msg in result.stderr for msg in
                                            ("schema", "Use separate settings and TLS Secrets")):
            raise ValueError(f"Expected chart validation failure for {setting}: {result.stderr}")
    print(f"PASS {len(invalid)} invalid configurations rejected")


def main():
    subprocess.run(["helm", "lint", "--strict", CHART], check=True)
    with tempfile.TemporaryDirectory() as tmp:
        directory = Path(tmp)
        defaults = render(CHART)
        compare_manifests(directory, defaults)
        check_overrides(defaults)
        check_invalid_values()
        output("helm", "package", CHART, "--destination", directory)
        archive, = directory.glob("*.tgz")
        if render(archive) != defaults:
            raise ValueError("Packaged chart renders different manifests")
        print(f"PASS {archive.name} matches the source chart and kubectl base")


if __name__ == "__main__":
    main()
