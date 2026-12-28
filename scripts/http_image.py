"""Plan GHCR publication using the verified JAR and stable release metadata."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

from package_plugins import JAR, project_version
from release_version import STABLE_TAG


def verify_release(tag, release, jar):
    if (release["tag_name"] != tag or release["draft"] or release["prerelease"]
            or not release["published_at"]):
        raise ValueError("Expected a published stable release")
    assets = [asset for asset in release["assets"] if asset["name"] == JAR]
    expected = "sha256:" + hashlib.sha256(jar.read_bytes()).hexdigest()
    if len(assets) != 1 or assets[0]["state"] != "uploaded" or assets[0].get("digest") != expected:
        raise ValueError("Verified JAR does not match the published release")


def existing_digest(tag):
    image = f"ghcr.io/letenkov/threads-mcp:{tag}"
    result = subprocess.run(["docker", "buildx", "imagetools", "inspect", image, "--raw"],
                            capture_output=True)
    if result.returncode:
        # Only an explicit missing manifest permits a new tag. Fail closed on all other errors.
        if result.stderr.strip() == f"ERROR: {image}: not found".encode():
            return ""
        raise RuntimeError(f"Cannot check GHCR manifest for {image}")
    if not json.loads(result.stdout).get("manifests"):
        raise ValueError(f"Expected a multi-platform index for {image}")
    return "sha256:" + hashlib.sha256(result.stdout).hexdigest()


def plan(sha_tag, version):
    digest = existing_digest(sha_tag)
    if version:
        current = existing_digest(version)
        if current:
            if current != digest:
                raise ValueError("Release tag already belongs to another image")
            return digest, False
    return digest, bool(version)


def series_target(version, digest, tags):
    """Advance only from a known older patch, never past a published newer one."""
    series, patch = version.rsplit(".", 1)
    current = existing_digest(series)
    known = not current or current == digest
    for tag in tags:
        if not re.fullmatch(STABLE_TAG, tag) or not tag.startswith(f"v{series}."):
            continue
        other = int(tag.rsplit(".", 1)[1])
        if other == int(patch) or (other < int(patch) and known):
            continue
        published = existing_digest(tag[1:])
        if published and other > int(patch):
            return ""
        if published and published == current:
            known = True
    if not known:
        raise ValueError("Cannot identify the current series image, refusing to replace it")
    return series if not current or current != digest else ""


def release_tag(env):
    tag = env.get("RELEASE_TAG", "")
    if env.get("GITHUB_EVENT_NAME") == "release":
        if not re.fullmatch(STABLE_TAG, tag) or env.get("GITHUB_REF") != f"refs/tags/{tag}":
            raise ValueError("Expected the stable tag of the release event")
    return tag


def main():
    tag = release_tag(os.environ)
    version = ""
    if tag:
        version = project_version(tag)
        release = json.loads(subprocess.check_output([
            "gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/releases/tags/{tag}"]))
        verify_release(tag, release, Path("target") / JAR)
        subprocess.run(["git", "diff", "--exit-code", "--quiet", f"refs/tags/{tag}^{{commit}}",
                        "HEAD", "--", "deploy/http/Dockerfile", "deploy/http/Dockerfile.dockerignore"],
                       check=True)

    digest, create = plan("sha-" + os.environ["GITHUB_SHA"], version)
    series = ""
    if version:
        tags = subprocess.check_output(["git", "tag", "--list"], text=True).splitlines()
        series = series_target(version, digest, tags)
    print(f"series={series}")
    print(f"digest={digest}")
    print(f"version={version}")
    print(f"create_version={str(create).lower()}")


if __name__ == "__main__":
    main()
