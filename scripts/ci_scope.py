"""Select CI work for the event before running the build matrix."""
import os
import re
import subprocess

from release_version import STABLE_TAG

ROOT_DOCS = {"README.md", "README.ru.md", "AGENTS.md", "CHANGELOG.md",
             "CONTRIBUTING.md", "SECURITY.md"}


def docs_only(event, ref, base, *, head="HEAD", cwd=None):
    if event != "pull_request" and (event != "push" or ref != "refs/heads/main"):
        return False
    if not base or not base.strip("0"):
        return False
    # Include both sides of renames. Never trust a truncated API file list.
    diff = subprocess.run(["git", "diff", "--no-renames", "--name-only", "-z",
                           base, head, "--"], cwd=cwd, stdout=subprocess.PIPE)
    if diff.returncode or not diff.stdout:
        return False
    paths = os.fsdecode(diff.stdout).rstrip("\0").split("\0")
    return all(p in ROOT_DOCS or p.startswith("website/")
               or p == ".github/workflows/website.yml"
               or (p.startswith("docs/") and p.endswith(".md"))
               for p in paths)


def scope(event, ref, base):
    # A stable release uses the same ref as the tag push. Only the push is cheap.
    if event == "push" and re.fullmatch(rf"refs/tags/{STABLE_TAG}", ref):
        return "tag"
    return "docs" if docs_only(event, ref, base) else "full"


if __name__ == "__main__":
    selected = scope(os.environ["GITHUB_EVENT_NAME"], os.environ["GITHUB_REF"], os.environ.get("BASE_SHA"))
    print(f"scope={selected}")
