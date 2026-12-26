"""Offline release checks for tracked Markdown, including links in historical files."""
import argparse
import posixpath
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import unquote

from release_version import PROJECT_VERSION, STABLE_VERSION, matches_release

ROOT = Path(__file__).resolve().parents[1]
PUBLIC_TOOLS = "scripts/public_tools.txt"
REQUIRED = ("PRIVACY.md", "PRIVACY.ru.md", "SECURITY.md", "LICENSE")
REPO = "letenkov/threads-mcp-spring-ai"
URL = f"https://github.com/{REPO}"
PENDING = re.compile(
    r"\b(unreleased|in testing|pending before release|draft release notes|test ZIP|"
    r"на проверке|в тестировании|в разработке|в следующей версии|тестов\w* ZIP|"
    r"черновик описания релиза)\b|^\s*(?:[#* ]+)?(?:draft|черновик)\**\s*(?:[·—:]|$)", re.I)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True)


def snapshot(commit=None):
    """Read working files for local feedback or immutable Git blobs for publication."""
    names = (git("ls-tree", "-r", "--name-only", "-z", commit) if commit
             else git("ls-files", "-z"))
    files = set(names.split("\0")) - {""}
    docs = {}
    for path in sorted(files):
        if path.lower().endswith(".md") or path in ("pom.xml", "LICENSE", PUBLIC_TOOLS):
            if not commit and path in (*REQUIRED, PUBLIC_TOOLS) and not (ROOT / path).is_file():
                files.remove(path)
                continue
            docs[path] = (git("show", f"{commit}:{path}") if commit
                          else (ROOT / path).read_text(encoding="utf-8"))
    return files, docs


def links(files, docs):
    anchors = {}
    directories = {str(parent) for f in files for parent in Path(f).parents}
    for path, text in docs.items():
        headings = re.findall(r"^#+ (.*)$", text, re.M)
        anchors[path] = {re.sub(r"[^\w -]", "", h.lower()).replace(" ", "-") for h in headings}
        anchors[path].update(re.findall(r'<a\s+(?:id|name)="([^"]+)"', text))
    for path, text in docs.items():
        for match in re.finditer(r"\]\(([^) ]+)\)", text):
            link = match[1]
            if "://" in link or link.startswith("mailto:"):
                continue
            url, _, anchor = unquote(link).partition("#")
            dest = posixpath.normpath(posixpath.join(posixpath.dirname(path), url)) if url else path
            if (dest not in files and dest not in directories) or (
                    anchor and dest.endswith(".md") and anchor not in anchors.get(dest, set())):
                line = text.count("\n", 0, match.start()) + 1
                label = text[text.rfind("\n", 0, match.start()) + 1:match.start()]
                tool = re.search(r"\[`(threads_\w+)`$", label)
                context = f" for {tool[1]}" if tool else ""
                yield f"{path}:{line}: broken local link {link}{context}"


def readme_tools(path, text, lang, expected):
    """Only linked names in the tool column of the public table count."""
    header = "Tool" if lang == "en" else "Инструмент"
    image_sections = {
        "threads_prepare_image": ("enable-the-preview", "включение"),
        "threads_publish_image": ("live-image-publishing", "реальная-публикация"),
    }
    text = re.sub(r"<!--.*?-->", lambda m: "\n" * m[0].count("\n"), text, flags=re.S)
    lines = text.splitlines()
    seen = set()
    in_table = False
    fence = None
    for number, line in enumerate(lines, 1):
        line = line.strip()
        if fence:
            if re.fullmatch(fence + r"+", line):
                fence = None
            continue
        if marker := re.match(r"`{3,}|~{3,}", line):
            fence = marker[0]
            in_table = False
            continue
        if not line.startswith("|"):
            in_table = False
            continue
        cells = [c.strip() for c in line[1:].removesuffix("|").split("|")]
        if len(cells) == 3 and cells[1] == header:
            in_table = False
            if number < len(lines) and re.fullmatch(r"\s*\|(?:\s*:?-+:?\s*\|){3}\s*", lines[number]):
                in_table = True
            continue
        if not in_table or re.fullmatch(r"[|\s:-]+", line):
            continue
        where = f"{path}:{number}"
        match = re.fullmatch(r"\[`(threads_\w+)`\]\(([^)]+)\)", cells[1]) if len(cells) == 3 else None
        if not match:
            name = re.search(r"threads_\w+", line)
            yield f"{where}: invalid tool row for {name[0] if name else 'unknown tool'}"
            continue
        name, link = match.groups()
        if name in seen:
            yield f"{where}: duplicate tool {name}"
        seen.add(name)
        if name not in expected:
            yield f"{where}: unexpected tool {name}"
        if not cells[0] or not cells[2]:
            yield f"{where}: missing task or access for {name}"
        target = f"docs/{lang}/tools.md#{name}"
        if name in image_sections:
            target = f"docs/{lang}/images.md#{image_sections[name][0 if lang == 'en' else 1]}"
        if link != target:
            yield f"{where}: {name} must link to {target}"
    for name in sorted(expected - seen):
        yield f"{path}: missing tool {name}"


def tool_errors(docs, catalog_dir=None):
    names = docs.get(PUBLIC_TOOLS, "").splitlines()
    expected = set(names)
    if not expected:
        yield f"{PUBLIC_TOOLS}: missing or empty tool list"
        return
    for name in sorted(expected):
        if not re.fullmatch(r"threads_[a-z0-9_]+", name) or name == "threads_bootstrap_ping" or names.count(name) != 1:
            yield f"{PUBLIC_TOOLS}: invalid or duplicate public tool {name!r}"
    for path, lang in (("README.md", "en"), ("README.ru.md", "ru")):
        yield from readme_tools(path, docs.get(path, ""), lang, expected)
    if catalog_dir is None:
        return
    actual = set()
    for client in ("http", "stdio", "desktop"):
        path = catalog_dir / f"{client}-tools.txt"
        if not path.is_file() or not (tools := path.read_text(encoding="utf-8").splitlines()):
            yield f"{path}: missing or empty tools/list report"
            continue
        actual.update(tools)
    for name in sorted(expected - actual):
        yield f"{PUBLIC_TOOLS}: {name} missing from tools/list"
    for name in sorted(actual - expected):
        yield f"{PUBLIC_TOOLS}: unexpected tool {name} in tools/list"


def validate(files, docs, tag=None, catalog_dir=None):
    errors = list(links(files, docs))
    errors.extend(tool_errors(docs, catalog_dir))

    def require(path, *values):
        for value in values:
            if value not in docs.get(path, ""):
                errors.append(f"{path}: expected {value}")

    for path in REQUIRED:
        if path not in files or not docs.get(path, "").strip():
            errors.append(f"{path}: missing or empty required document")
    for readme, policy in (("README.md", "PRIVACY.md"), ("README.ru.md", "PRIVACY.ru.md")):
        require(readme, f"]({policy})", "](SECURITY.md)", "](LICENSE)")
        require("docs/README.md", f"](../{policy})")

    pom = ET.fromstring(docs["pom.xml"]).findtext("{*}version", "")
    releases = re.findall(rf"^## ({STABLE_VERSION}) — \d{{4}}-\d{{2}}-\d{{2}}$", docs.get("CHANGELOG.md", ""), re.M)
    if not releases:
        return errors + ["CHANGELOG.md: missing dated release"]
    # Development snapshots still point users at the last stable downloads.
    version = releases[0] if pom.endswith("-SNAPSHOT") else pom
    current = "v" + version
    if not re.fullmatch(PROJECT_VERSION, pom) or (tag is not None and not matches_release(pom, tag)):
        errors.append(f"pom.xml: invalid stable release {tag} for {pom}")
    if releases[0] != version:
        errors.append(f"CHANGELOG.md: first dated release must be {version}")
    notes = f"docs/releases/{current}.md"
    report = f"docs/development/{current}-review.md"
    release_url = f"{URL}/releases/tag/{current}"
    require(notes, f"# Threads MCP Spring AI {version}\n", release_url)
    if not docs.get(report, "").startswith(f"# Threads MCP Spring AI {current} "):
        errors.append(f"{report}: missing current verification heading")
    for lang in ("en", "ru"):
        for page in ("publishing", "tools", "configuration", "troubleshooting"):
            require(f"docs/{lang}/{page}.md", current)
    require("docs/README.md", f"(releases/{current}.md)", f"| {current} |", f"(development/{current}-review.md)")
    require("docs/ROADMAP.md", f"Текущая версия — [{current}](releases/{current}.md)")
    for readme in ("README.md", "README.ru.md"):
        require(readme, f"**{current}**", f"badge/release-{current}-", release_url, f"({notes})", f"({report})")
    for lang in ("en", "ru"):
        for page, asset in (("installation", "threads-mcp-spring-ai.jar"),
                            ("plugin-installation", f"threads-mcp-{version}.zip")):
            url = f"{URL}/releases/download/{current}/{asset}"
            require(f"docs/{lang}/{page}.md", url + ")", url + ".sha256)")
    for lang, other in (("en", "ru"), ("ru", "en")):
        for path in docs:
            if path.startswith(f"docs/{lang}/"):
                peer = path.replace(f"docs/{lang}/", f"docs/{other}/", 1)
                if peer not in docs:
                    errors.append(f"{path}: missing translation {peer}")

    active = {"README.md", "README.ru.md", "SECURITY.md", "docs/README.md", notes,
              "docs/development/architecture.md", "docs/development/testing.md",
              "docs/development/building.md", "docs/development/threads-api.md"}
    for path, text in docs.items():
        if path not in active and not path.startswith(("docs/en/", "docs/ru/")) and path not in ("docs/ROADMAP.md", report):
            continue
        if path == "docs/README.md":
            text = text.split("\n## Releases and history", 1)[0]
        if path == report:
            text = "\n## ".join(text.split("\n## ", 2)[:2])
        if path == "docs/ROADMAP.md":
            text = text.split("## Backlog", 1)[0]
        for number, line in enumerate(text.splitlines(), 1):
            if (path.startswith(("docs/en/", "docs/ru/")) or path in
                    ("README.md", "README.ru.md", "docs/README.md", "docs/ROADMAP.md")) and re.search(
                    r"\bI[1-6]\b", line, re.I):
                errors.append(f"{path}:{number}: use the feature name instead of the image milestone")
            if PENDING.search(line) or re.search(
                    rf"(?:тестирование|upcoming) {re.escape(current)}\b|{re.escape(current)} (?:draft|черновик)\b",
                    line, re.I):
                errors.append(f"{path}:{number}: unfinished release status")
            # Local build commands use the Maven version. Published assets use the dated release.
            if path in ("docs/development/building.md", "docs/development/testing.md",
                        "docs/en/images.md", "docs/ru/images.md"):
                local_zip = rf"(?<![^\s`])target/desktop-import/threads-mcp-({PROJECT_VERSION})\.zip\b"
                if any(v != pom for v in re.findall(local_zip, line)):
                    errors.append(f"{path}:{number}: local ZIP must match {pom}")
                line = re.sub(local_zip, "", line)
            # Scope version checks to current references, preserving rollback and history.
            refs = re.findall(rf"(?:releases/(?:tag|download)/v|archive/refs/tags/v|"
                              rf"badge/release-v|threads-mcp-| · v|^\*\*v)({PROJECT_VERSION})", line)
            if path in ("README.md", "README.ru.md") or (
                    path == "docs/README.md" and line.startswith("[v")):
                refs.extend(re.findall(rf"\bv({STABLE_VERSION})", line))
            if any(ref != version for ref in refs):
                errors.append(f"{path}:{number}: stale version, expected {current}")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", help="Require a stable tag matching pom.xml")
    parser.add_argument("--ref", help="Check a Git commit instead of the working tree")
    parser.add_argument("--catalog-dir", type=Path, help="Require HTTP, STDIO and Desktop tools/list reports")
    args = parser.parse_args()
    commit = git("rev-parse", "--verify", "--end-of-options", args.ref + "^{commit}").strip() if args.ref else None
    files, docs = snapshot(commit)
    errors = validate(files, docs, args.tag, args.catalog_dir)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    markdown_count = sum(path.lower().endswith(".md") for path in docs)
    print(f"Release documentation OK ({markdown_count} Markdown files, {commit or 'working tree'})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
