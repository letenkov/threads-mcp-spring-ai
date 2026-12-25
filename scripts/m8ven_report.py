"""Report an anonymous M8ven reading for one published commit."""
import json
import os
import re
from http.client import HTTPException
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, build_opener

REPO = "letenkov/threads-mcp-spring-ai"
LISTING = f"https://m8ven.ai/mcp/{REPO}"
GRADES = ("A", "B", "C", "D", "F")
BASELINE = "B"  # v0.6.1, 2396b43, 2026-12-25T23:32:06Z


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def lookup(url):
    with build_opener(NoRedirect).open(url, timeout=10) as response:
        return json.loads(response.read(65536))


def assessment(data, sha):
    if not isinstance(data, dict):
        return "Invalid response. No rating available."
    if data.get("commit_read") is False:
        return "M8ven has not read this commit yet. Check the commit link again later."
    if (data.get("matches_requested_commit") is not True or
            data.get("commit_read") is not True or data.get("commit_sha") != sha):
        return "The reading does not confirm this exact commit. No rating shown."
    if data.get("current") is not True:
        return "No current rating for this commit."
    grade = data.get("trust_grade")
    verdict = data.get("verdict")
    if grade not in GRADES or verdict not in ("green", "yellow", "red"):
        return "No published trust grade and verdict for this commit."
    change = "unchanged"
    if grade != BASELINE:
        change = "higher" if GRADES.index(grade) < GRADES.index(BASELINE) else "lower"
    return (f"Trust grade **{grade}** ({verdict}), {change} compared with "
            f"v0.6.1 ({BASELINE}).")


def report(sha, fetch=lookup):
    if not re.fullmatch("[0-9a-f]{40}", sha):
        raise ValueError("Expected a full Git commit SHA")
    query = urlencode({"url": f"https://github.com/{REPO}", "commit": sha})
    url = f"https://m8ven.ai/api/mcp/score?{query}"
    try:
        result = assessment(fetch(url), sha)
    except (OSError, HTTPException, ValueError, RecursionError):
        result = "M8ven unavailable or response invalid. No rating shown."
    return (f"### [M8ven]({LISTING}) · [Commit {sha}]({url})\n\n"
            f"{result}\n\nAdvisory only. Java analysis is partial.")


if __name__ == "__main__":
    print(report(os.environ["GITHUB_SHA"]))
