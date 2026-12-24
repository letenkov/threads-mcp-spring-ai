"""Validate the four local assets and complete an existing stable GitHub release."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from package_plugins import JAR, package, project_version


def verify(root, tag):
    version = project_version(tag)
    plugin = f"threads-mcp-{version}.zip"
    names = (JAR, JAR + ".sha256", plugin, plugin + ".sha256")
    if set(root.iterdir()) != {root / name for name in names} or any(
            p.is_symlink() or not p.is_file() for p in root.iterdir()):
        raise ValueError("Expected exactly four regular release files")
    package(root / JAR, root, tag, verify=root / plugin)
    digest = hashlib.sha256((root / JAR).read_bytes()).hexdigest()
    if (root / names[1]).read_bytes() != f"{digest}  {JAR}\n".encode("ascii"):
        raise ValueError("JAR checksum or filename mismatch")
    return names


class GitHubRelease:
    def __init__(self, repo, release_id, tag, commit):
        self.repo = repo
        self.release_id = int(release_id)
        self.tag = tag
        self.commit = commit

    def get(self, path):
        return json.loads(subprocess.check_output(["gh", "api", f"repos/{self.repo}/{path}"]))

    def assets(self):
        release = self.get(f"releases/{self.release_id}")
        if (release["id"] != self.release_id or release["tag_name"] != self.tag
                or release["draft"] or release["prerelease"] or not release["published_at"]):
            raise ValueError("Expected the original published stable release")
        ref = self.get(f"git/ref/tags/{self.tag}")["object"]
        if ref["type"] == "tag":
            ref = self.get(f"git/tags/{ref['sha']}")["object"]
        if ref["type"] != "commit" or ref["sha"] != self.commit:
            raise ValueError("Tag does not resolve to the verified commit")
        result = {}
        for asset in release["assets"]:
            name = asset["name"]
            if name in result or asset["state"] != "uploaded":
                raise ValueError("Duplicate or incomplete release asset")
            result[name] = int(asset["id"])
        return result

    def download(self, asset_id, path):
        with path.open("wb") as stream:
            subprocess.run(["gh", "api", f"repos/{self.repo}/releases/assets/{asset_id}",
                            "-H", "Accept: application/octet-stream"], stdout=stream, check=True)

    def upload(self, path):
        # gh rejects duplicate names by default. Never use --clobber.
        subprocess.run(["gh", "release", "upload", self.tag, str(path),
                        "--repo", self.repo], check=True)


def publish(root, release):
    names = verify(root, release.tag)
    with TemporaryDirectory() as work:
        downloaded = Path(work)

        def compare(assets):
            for name in names:
                if name in assets:
                    release.download(assets[name], downloaded / name)
                    if (downloaded / name).read_bytes() != (root / name).read_bytes():
                        raise ValueError(f"Release asset conflict: {name}")

        existing = release.assets()
        compare(existing)
        for name in names:
            if name not in existing:
                if release.assets() != existing:
                    raise ValueError("Release changed during upload. Recheck before retrying.")
                release.upload(root / name)
                updated = release.assets()
                if name not in updated or updated != {**existing, name: updated[name]}:
                    raise ValueError(f"Unexpected release state after uploading {name}")
                existing = updated
        final = release.assets()
        if not set(names).issubset(final):
            raise ValueError("Incomplete release")
        compare(final)
        verify(downloaded, release.tag)


if __name__ == "__main__":
    env = os.environ
    if env["GITHUB_EVENT_NAME"] != "release":
        raise SystemExit("Expected a release event")
    event = json.loads(Path(env["GITHUB_EVENT_PATH"]).read_bytes())
    release = event["release"]
    if (event["action"] != "published" or release["draft"] or release["prerelease"]
            or env["GITHUB_REF"] != "refs/tags/" + release["tag_name"]):
        raise SystemExit("Expected a published stable release tag")
    publish(Path("dist"), GitHubRelease(env["GITHUB_REPOSITORY"], release["id"],
                                      release["tag_name"], env["GITHUB_SHA"]))
