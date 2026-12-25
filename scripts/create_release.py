"""Validate the exact main commit. Publication requires explicit owner approval."""
import argparse
import json
import posixpath
import re
import subprocess
from urllib.parse import urlsplit

from check_release_docs import REPO, URL, git, snapshot, validate


def api(endpoint):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{REPO}/{endpoint}"], text=True))


def release_body(notes, tag):
    """Resolve repository links because GitHub Releases has no docs/releases base."""
    def resolve(match):
        link = match[1]
        if urlsplit(link).scheme or link.startswith("#"):
            return match[0]
        path = posixpath.normpath(posixpath.join("docs/releases", link))
        return f"]({URL}/blob/{tag}/{path})"

    return re.sub(r"\]\(([^) ]+)\)", resolve, notes.partition("\n")[2].strip())


def prepare(tag, title, publish=False):
    sha = git("rev-parse", "--verify", "HEAD").strip()
    if git("status", "--porcelain", "--untracked-files=no"):
        raise SystemExit("Tracked changes present. Use a clean checkout of the reviewed commit.")
    files, docs = snapshot(sha)
    errors = validate(files, docs, tag)
    if errors:
        raise SystemExit("\n".join(errors))
    runs = api(f"actions/workflows/ci.yml/runs?branch=main&event=push&head_sha={sha}")["workflow_runs"]
    if not runs or runs[0]["head_sha"] != sha or runs[0]["conclusion"] != "success":
        raise SystemExit(f"No successful main CI for {sha}")
    refs = api(f"git/matching-refs/tags/{tag}")
    if any(item["ref"] == f"refs/tags/{tag}" for item in refs):
        raise SystemExit(f"{tag} already exists. Inspect the existing release.")
    if api("git/ref/heads/main")["object"]["sha"] != sha:
        raise SystemExit("HEAD differs from GitHub main. Review the new commit first.")
    body = release_body(docs[f"docs/releases/{tag}.md"], tag)
    print(f"{REPO} {tag} — {title} ({sha})", flush=True)
    if not publish:
        print(body)
        print("Dry run. No tag or release created.")
        return
    subprocess.run(["gh", "release", "create", tag, "--repo", REPO, "--target", sha,
                    "--title", f"{tag} — {title}", "--notes-file", "-"], input=body,
                   text=True, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("--title", required=True, help="Short title without the version")
    parser.add_argument("--publish", action="store_true", help="Create the public GitHub release and tag")
    args = parser.parse_args()
    prepare(args.tag, args.title, args.publish)
