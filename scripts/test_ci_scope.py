import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from ci_scope import docs_only, scope


class ScopeTests(unittest.TestCase):
    def test_release_tag_and_publication_have_one_full_build(self):
        ref = "refs/tags/v0.8.1"
        with patch("ci_scope.subprocess.run") as diff:
            decisions = [scope(event, ref, "0" * 40) for event in ("push", "release")]
            self.assertEqual(decisions, ["tag", "full"])
            diff.assert_not_called()

    def test_standalone_tag_and_manual_verification(self):
        ref = "refs/tags/v10.11.123"
        self.assertEqual(scope("push", ref, None), "tag")
        self.assertEqual(scope("workflow_dispatch", ref, None), "full")
        self.assertEqual(scope("workflow_dispatch", "refs/heads/main", None), "full")

    def test_other_tags_and_branches_keep_full_verification(self):
        for ref in ("tags/nightly", "tags/vnext", "tags/v1.2", "tags/v1.2.3-rc.1",
                    "tags/v1.2.3-SNAPSHOT", "tags/v１.2.3", "tags/v1.2.3/test", "tags/1.2.3", "heads/v1.2.3"):
            with self.subTest(ref=ref):
                self.assertEqual(scope("push", "refs/" + ref, None), "full")

    def test_main_and_pr_scope(self):
        for event, ref in [("push", "refs/heads/main"), ("pull_request", "refs/pull/42/merge")]:
            with self.subTest(event=event), patch("ci_scope.subprocess.run") as diff:
                diff.return_value = subprocess.CompletedProcess([], 0, b"README.md\0")
                self.assertEqual(scope(event, ref, "abc"), "docs")
                for path in (b"pom.xml", b"deploy/helm/threads-mcp/values.yaml",
                             b"deploy/helm/check.py", b"deploy/kubernetes/deployment.yaml"):
                    with self.subTest(path=path):
                        diff.return_value = subprocess.CompletedProcess([], 0, path + b"\0")
                        self.assertEqual(scope(event, ref, "abc"), "full")

    def test_move_out_of_packaged_skills_is_not_docs_only(self):
        with tempfile.TemporaryDirectory() as root:
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            git("init", "-q")
            skill = Path(root, "plugin/skills/demo/SKILL.md")
            skill.parent.mkdir(parents=True)
            skill.write_text("test")
            git("add", "plugin")
            base = git("write-tree")
            docs = Path(root, "docs")
            docs.mkdir()
            skill.rename(docs / "guide.md")
            git("add", "-A")
            head = git("write-tree")
            self.assertFalse(docs_only("pull_request", "refs/pull/1/merge", base,
                                       head=head, cwd=root))

    def test_only_documentation(self):
        with patch("ci_scope.subprocess.run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, b"README.md\0docs/ru/images.md\0")
            self.assertTrue(docs_only("pull_request", "refs/pull/1/merge", "abc"))
            self.assertTrue(docs_only("push", "refs/heads/main", "abc"))
            self.assertIn("--no-renames", run.call_args.args[0])
            self.assertFalse(docs_only("push", "refs/tags/v1.0.0", "abc"))
            for event in ("workflow_dispatch", "release"):
                self.assertFalse(docs_only(event, "refs/heads/main", "abc"))

    def test_website_is_checked_separately(self):
        with patch("ci_scope.subprocess.run") as run:
            paths = b"website/.vitepress/config.mjs\0website/package-lock.json\0.github/workflows/website.yml\0"
            run.return_value = subprocess.CompletedProcess([], 0, paths)
            self.assertTrue(docs_only("pull_request", "refs/pull/1/merge", "abc"))
            run.return_value = subprocess.CompletedProcess([], 0, paths + b"pom.xml\0")
            self.assertFalse(docs_only("push", "refs/heads/main", "abc"))

    def test_mixed_and_packaged_files_require_build(self):
        with patch("ci_scope.subprocess.run") as run:
            for path in ("plugin/skills/tool/SKILL.md", "docs/demo.py", "src/main/file.md",
                         "pom.xml", "scripts/public_tools.txt", ".github/workflows/ci.yml", "scripts/check_release_docs.py"):
                with self.subTest(path=path):
                    run.return_value = subprocess.CompletedProcess([], 0, (path + "\0docs/new.md\0").encode())
                    self.assertFalse(docs_only("push", "refs/heads/main", "abc"))

    def test_missing_base_failed_or_empty_diff_requires_build(self):
        with patch("ci_scope.subprocess.run") as run:
            for base in (None, "", "0" * 40):
                self.assertFalse(docs_only("pull_request", "", base))
            run.assert_not_called()
            for code, output in ((1, b"README.md\0"), (0, b"")):
                run.return_value = subprocess.CompletedProcess([], code, output)
                self.assertFalse(docs_only("pull_request", "", "abc"))
