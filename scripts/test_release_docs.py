import io
from pathlib import Path
import subprocess
import tempfile
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

from check_release_docs import URL, snapshot, validate
from create_release import prepare


def fixture():
    version = "1.2.3"
    tag = "v" + version
    release = f"{URL}/releases/tag/{tag}"
    notes = f"docs/releases/{tag}.md"
    report = f"docs/development/{tag}-review.md"
    docs = {
        "pom.xml": f"<project><version>{version}</version></project>",
        "CHANGELOG.md": f"## Unreleased\n\n## {version} — 2026-01-01",
        "docs/README.md": f"(releases/{tag}.md) (development/{tag}-review.md)\n\n## History\n| {tag} |",
        "docs/ROADMAP.md": f"Текущая версия — [{tag}](releases/{tag}.md)",
        notes: f"# Threads MCP Spring AI {version}\n\n{release}\n[Guide](../en/tools.md#tools)",
        report: f"# Threads MCP Spring AI {tag} verification report",
        "docs/releases/v1.0.0.md": "Old release v1.0.0",
    }
    docs.update({"LICENSE": "MIT License", "SECURITY.md": "# Security",
                 "PRIVACY.md": "# Privacy", "PRIVACY.ru.md": "# Конфиденциальность"})
    for lang, readme in (("en", "README.md"), ("ru", "README.ru.md")):
        docs[readme] = f"**{tag}** badge/release-{tag}- {release} [Notes]({notes}) [Report]({report})"
        policy = "PRIVACY.md" if lang == "en" else "PRIVACY.ru.md"
        docs[readme] += f" [Privacy]({policy}) [Security](SECURITY.md) [MIT](LICENSE)"
        docs["docs/README.md"] += f" [Privacy](../{policy})"
        for page in ("tools", "configuration", "publishing", "troubleshooting"):
            docs[f"docs/{lang}/{page}.md"] = f"# Tools\n{tag}\nRollback to v1.0.0"
        for page, file in (("installation", "threads-mcp-spring-ai.jar"),
                           ("plugin-installation", f"threads-mcp-{version}.zip")):
            url = f"{URL}/releases/download/{tag}/{file}"
            docs[f"docs/{lang}/{page}.md"] = f"[File]({url}) [Checksum]({url}.sha256)"
    return docs


class DocumentationTests(unittest.TestCase):
    def test_event_tree_rejects_missing_policy_even_when_checkout_has_it(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name, text in fixture().items():
                file = root / name
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text(text, encoding="utf-8")

            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            git("init", "-q")
            git("add", "-f", ".")
            with patch("check_release_docs.ROOT", root):
                self.assertEqual(validate(*snapshot(git("write-tree"))), [])
                for policy in ("PRIVACY.md", "PRIVACY.ru.md"):
                    with self.subTest(policy=policy):
                        git("update-index", "--force-remove", policy)
                        errors = validate(*snapshot(git("write-tree")))
                        self.assertTrue(any(e.startswith(policy + ":") for e in errors))
                        git("add", "-f", policy)

    def test_release_and_historical_references(self):
        docs = fixture()
        self.assertEqual(validate(set(docs), docs, "v1.2.3"), [])

    def test_required_documents_even_without_a_release_tag(self):
        for path in ("PRIVACY.md", "PRIVACY.ru.md", "SECURITY.md", "LICENSE"):
            for value in (None, "  "):
                with self.subTest(path=path, value=value):
                    docs = fixture()
                    if value is None:
                        del docs[path]
                    else:
                        docs[path] = value
                    self.assertTrue(any(e.startswith(path + ":") for e in validate(set(docs), docs)))

    def test_regressions_block_release(self):
        for path, old, new in [
            ("README.md", "](PRIVACY.md)", "](PRIVACY.ru.md)"),
            ("README.ru.md", "](PRIVACY.ru.md)", "](PRIVACY.md)"),
            ("docs/README.md", "](../PRIVACY.ru.md)", "](../PRIVACY.md)"),
            ("README.md", "badge/release-v1.2.3", "badge/release-v1.2.2"),
            ("README.ru.md", "**v1.2.3**", "**v1.2.3 на проверке**"),
            ("docs/README.md", "## History", "Draft release notes"),
            ("docs/development/v1.2.3-review.md", "1.2.3", "1.2.2"),
            ("docs/releases/v1.2.3.md", "1.2.3\n", "1.2.3\n**Draft**\n"),
            ("docs/ROADMAP.md", "v1.2.3", "v1.2.2"),
            ("CHANGELOG.md", "1.2.3", "1.2.2"),
            ("docs/releases/v1.2.3.md", "Guide", "Draft · Unreleased"),
            ("docs/releases/v1.2.3.md", "#tools", "#wrong"),
            ("docs/en/installation.md", ".jar.sha256", ".jar"),
            ("docs/ru/plugin-installation.md", "download/v1.2.3", "download/v1.2.2"),
            ("docs/ru/tools.md", "Rollback", "**В следующей версии.**"),
            ("docs/en/tools.md", "Rollback", "**Unreleased.**"),
            ("docs/en/tools.md", "Rollback", "Image preview I3"),
            ("docs/ru/tools.md", "Rollback", "См. этап I6"),
            ("docs/en/publishing.md", "Rollback", "v1.2.3 in testing"),
            ("docs/en/plugin-installation.md", "File", "threads-mcp-1.0.0.zip"),
        ]:
            with self.subTest(path=path, old=old):
                docs = fixture()
                self.assertIn(old, docs[path])
                docs[path] = docs[path].replace(old, new)
                self.assertTrue(any(path in e for e in validate(set(docs), docs, "v1.2.3")))

    def test_missing_translation_and_broken_link(self):
        docs = fixture()
        docs["docs/en/extra.md"] = "[Missing](missing.md)"
        errors = validate(set(docs), docs)
        self.assertTrue(any("missing translation" in e for e in errors))
        self.assertTrue(any("broken local link" in e for e in errors))

    def test_local_zip_follows_pom_and_downloads_stay_stable(self):
        docs = fixture()
        docs["pom.xml"] = "<project><version>1.3.0-SNAPSHOT</version></project>"
        path = "docs/development/testing.md"
        command = "check --standard target/desktop-import/threads-mcp-{}.zip --images"
        docs[path] = command.format("1.3.0-SNAPSHOT")
        self.assertEqual(validate(set(docs), docs), [])
        for stale in ("1.2.3", "1.3.0", "1.4.0-SNAPSHOT"):
            docs[path] = command.format(stale)
            self.assertTrue(any("local ZIP" in e for e in validate(set(docs), docs)))
        docs[path] = command.format("1.3.0-SNAPSHOT")
        for version in ("1.3.0-SNAPSHOT", "1.2.3-SNAPSHOT"):
            docs["README.md"] = fixture()["README.md"] + f" {URL}/releases/download/v1.2.3/threads-mcp-{version}.zip"
            self.assertTrue(any("README.md" in e for e in validate(set(docs), docs)))

    def test_wrong_tag_and_snapshot(self):
        docs = fixture()
        self.assertTrue(validate(set(docs), docs, "v1.2.4"))
        docs["pom.xml"] = "<project><version>1.3.0-SNAPSHOT</version></project>"
        self.assertFalse(validate(set(docs), docs))
        self.assertTrue(validate(set(docs), docs, "v1.2.3"))
        self.assertTrue(validate(set(docs), docs, "v1.3.0-SNAPSHOT"))


class ReleaseCommandTests(unittest.TestCase):
    def setUp(self):
        self.docs = fixture()
        self.sha = "a" * 40
        self.runs = {"workflow_runs": [{"head_sha": self.sha, "conclusion": "success"}]}
        self.main = {"object": {"sha": self.sha}}
        self.api = self.enter_patch("create_release.api")
        self.enter_patch("create_release.git").side_effect = lambda cmd, *args: self.sha if cmd == "rev-parse" else ""
        self.enter_patch("create_release.snapshot").return_value = set(self.docs), self.docs
        self.run = self.enter_patch("create_release.subprocess.run")

    def enter_patch(self, name):
        mock = patch(name)
        self.addCleanup(mock.stop)
        return mock.start()

    def test_refuse_before_publication(self):
        for responses in [
            [{"workflow_runs": []}],
            [{"workflow_runs": [{"head_sha": self.sha, "conclusion": "failure"}]}],
            [self.runs, [{"ref": "refs/tags/v1.2.3"}]],
            [self.runs, [], {"object": {"sha": "changed"}}],
        ]:
            self.api.side_effect = responses
            with self.assertRaises(SystemExit):
                prepare("v1.2.3", "Test", True)
        self.run.assert_not_called()

    def test_stale_docs_stop_before_network(self):
        self.docs["README.ru.md"] += "\nv1.2.3 в тестировании"
        with self.assertRaises(SystemExit):
            prepare("v1.2.3", "Test", True)
        self.api.assert_not_called()
        self.run.assert_not_called()

    def test_preview_and_pinned_target(self):
        with redirect_stdout(io.StringIO()):
            self.api.side_effect = [self.runs, [], self.main] * 2
            prepare("v1.2.3", "Test")
            self.run.assert_not_called()
            prepare("v1.2.3", "Test", True)
        self.run.assert_called_once()
        cmd = self.run.call_args.args[0]
        self.assertEqual(cmd[cmd.index("--target") + 1], self.sha)
        self.assertIn(f"{URL}/blob/v1.2.3/docs/en/tools.md#tools", self.run.call_args.kwargs["input"])
