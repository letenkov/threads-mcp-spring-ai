import io
from pathlib import Path
import subprocess
import tempfile
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

from check_release_docs import PUBLIC_TOOLS, URL, snapshot, validate
from create_release import prepare


def fixture():
    version = "1.2.3"
    tag = "v" + version
    release = f"{URL}/releases/tag/{tag}"
    notes = f"docs/releases/{tag}.md"
    report = f"docs/development/{tag}-review.md"
    docs = {
        PUBLIC_TOOLS: "threads_get_profile\nthreads_get_thread\n",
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
        page = f"docs/{lang}/tools.md"
        header = "Tool" if lang == "en" else "Инструмент"
        docs[readme] += f"\n\n| Task | {header} | Access |\n|---|---|---|"
        for name in docs[PUBLIC_TOOLS].splitlines():
            docs[page] += f"\n## `{name}`"
            docs[readme] += f"\n| Read | [`{name}`]({page}#{name}) | Read |"
        for page, file in (("installation", "threads-mcp-spring-ai.jar"),
                           ("plugin-installation", f"threads-mcp-{version}.zip")):
            url = f"{URL}/releases/download/{tag}/{file}"
            docs[f"docs/{lang}/{page}.md"] = f"[File]({url}) [Checksum]({url}.sha256)"
    return docs


class ToolTableTests(unittest.TestCase):
    def setUp(self):
        self.docs = fixture()
        self.path = "README.ru.md"
        self.row = self.docs[self.path].splitlines()[-1]

    def check_error(self, name, reason):
        errors = validate(set(self.docs), self.docs)
        self.assertTrue(any(e.startswith(self.path + ":") and name in e and reason in e for e in errors), errors)

    def test_missing_even_if_mentioned_outside_table(self):
        self.docs[self.path] = self.docs[self.path].replace(self.row, "\nUse `threads_get_thread` here.")
        self.check_error("threads_get_thread", "missing")

    def test_code_sample_is_not_a_table(self):
        self.docs[self.path] = "```md\n" + self.docs[self.path] + "\n```"
        self.check_error("threads_get_thread", "missing")

    def test_extra_tool(self):
        self.docs[self.path] += "\n" + self.row.replace("threads_get_thread", "threads_bootstrap_ping")
        self.check_error("threads_bootstrap_ping", "unexpected")

    def test_duplicate(self):
        self.docs[self.path] += "\n" + self.row
        self.check_error("threads_get_thread", "duplicate")

    def test_translations_disagree(self):
        self.docs[self.path] = self.docs[self.path].replace("threads_get_thread", "threads_get_threads")
        self.check_error("threads_get_threads", "unexpected")
        self.check_error("threads_get_thread", "missing")

    def test_valid_but_wrong_target(self):
        for target in ("docs/en/tools.md#threads_get_thread", "docs/ru/tools.md#threads_get_profile"):
            with self.subTest(target=target):
                self.docs[self.path] = fixture()[self.path].replace("docs/ru/tools.md#threads_get_thread", target)
                self.check_error("threads_get_thread", "must link")

    def test_target_heading_removed(self):
        page = "docs/ru/tools.md"
        self.docs[page] = self.docs[page].replace("## `threads_get_thread`", "## Other")
        self.check_error("threads_get_thread", "broken local link")

    def test_missing_access(self):
        self.docs[self.path] = self.docs[self.path].replace(" | Read |", " | |")
        self.check_error("threads_get_thread", "missing task or access")

    def test_bad_inventory(self):
        for value in ("", "threads_bootstrap_ping", "threads_get_thread\nthreads_get_thread"):
            with self.subTest(value=value):
                self.docs[PUBLIC_TOOLS] = value
                self.assertTrue(any(error.startswith(PUBLIC_TOOLS + ":")
                                    for error in validate(set(self.docs), self.docs)))

    def test_image_sections(self):
        self.docs[PUBLIC_TOOLS] += "threads_prepare_image\nthreads_publish_image\n"
        for lang, path, preview, publish in (
                ("en", "README.md", "enable-the-preview", "live-image-publishing"),
                ("ru", "README.ru.md", "включение", "реальная-публикация")):
            page = f"docs/{lang}/images.md"
            self.docs[page] = f"## {preview}\n## {publish}"
            for name, anchor in (("threads_prepare_image", preview), ("threads_publish_image", publish)):
                self.docs[path] += f"\n| Image | [`{name}`]({page}#{anchor}) | Desktop |"
        self.assertEqual(validate(set(self.docs), self.docs), [])
        self.docs[self.path] = self.docs[self.path].replace("#включение", "#реальная-публикация")
        self.check_error("threads_prepare_image", "must link")

    def test_require_every_report_and_match_union(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def errors():
                return validate(set(self.docs), self.docs, catalog_dir=root)
            for client in ("http", "stdio"):
                (root / f"{client}-tools.txt").write_text("threads_get_profile\n")
            self.assertIn("desktop-tools.txt", str(errors()))
            desktop = root / "desktop-tools.txt"
            desktop.write_text("")
            self.assertIn("desktop-tools.txt", str(errors()))
            desktop.write_text("threads_get_thread\n")
            self.assertEqual(errors(), [])
            desktop.write_text("threads_extra\n")
            self.assertIn("threads_extra", str(errors()))
            self.assertIn("threads_get_thread", str(errors()))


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
            [{"workflow_runs": [{"head_sha": "other", "conclusion": "success"}]}],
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
