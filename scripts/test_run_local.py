import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import run_local


@unittest.skipUnless(os.name == "posix", "POSIX launcher")
class LauncherTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.file = self.root / ".env"
        self.file.write_text('THREADS_ACCESS_TOKEN="sample+abc=="\nTHREADS_USER_ID=42\n')
        self.file.chmod(0o600)

    def test_only_allowed_environment_reaches_java(self):
        (self.root / "target").mkdir()
        (self.root / "target/threads-mcp-spring-ai.jar").touch()
        with patch.object(run_local, "ROOT", self.root), patch("sys.argv", ["run_local.py", "--env-file"]), \
                patch.dict(os.environ, {"JAVA_TOOL_OPTIONS": "untrusted", "THREADS_ACCESS_TOKEN": "other"}), \
                patch("os.execvpe") as execute:
            run_local.main()
        _, args, env = execute.call_args.args
        self.assertNotIn("sample", str(args))
        self.assertNotIn("JAVA_TOOL_OPTIONS", env)
        self.assertEqual("sample+abc==", env["THREADS_ACCESS_TOKEN"])
        self.assertEqual("42", env["THREADS_USER_ID"])

    def test_loop_settings(self):
        with self.file.open("a") as file:
            file.write("THREADS_LOOP_THRESHOLD=3\nTHREADS_LOOP_WINDOW=45s\nTHREADS_LOOP_BLOCK=2m\n")
        settings = run_local.read_settings(self.file)
        self.assertEqual("3", settings["THREADS_LOOP_THRESHOLD"])
        self.assertEqual("45s", settings["THREADS_LOOP_WINDOW"])
        self.assertEqual("2m", settings["THREADS_LOOP_BLOCK"])

    def test_explicit_write_mode_only(self):
        with patch.dict(os.environ, {"THREADS_WRITE_ENABLED": "true"}):
            self.assertNotIn("THREADS_WRITE_ENABLED", run_local.read_settings(self.file))
        with self.file.open("a") as file:
            file.write("THREADS_WRITE_ENABLED=true\n")
        self.assertEqual("true", run_local.read_settings(self.file)["THREADS_WRITE_ENABLED"])

    def test_rejects_bad_settings(self):
        for other in ("THREADS_ACCESS_TOKEN=duplicate", "THREADS_WRITE_ENABLED=yes",
                      "THREADS_LOOP_THRESHOLD=1", "THREADS_LOOP_WINDOW=-1s", "THREADS_LOOP_BLOCK=0s",
                      "JAVA_TOOL_OPTIONS=bad", "THREADS_READ_TIMEOUT=$(id)", "THREADS_API_VERSION=../"):
            self.file.write_text("THREADS_ACCESS_TOKEN=sample\n" + other)
            with self.assertRaises(ValueError):
                run_local.read_settings(self.file)
        self.file.write_text("# no token\n")
        with self.assertRaises(ValueError):
            run_local.read_settings(self.file)

    def test_rejects_shared_files_and_symlinks(self):
        self.file.chmod(0o644)
        with self.assertRaises(ValueError):
            run_local.read_settings(self.file)
        self.file.chmod(0o600)
        link = self.root / "link"
        link.symlink_to(self.file)
        with self.assertRaises(OSError):
            run_local.read_settings(link)

    def test_managed_restart_without_token(self):
        self.file.write_text("THREADS_TOKEN_MANAGEMENT_ENABLED=true\nTHREADS_USER_ID=42\n"
                             "THREADS_TOKEN_STORAGE_TYPE=file\nTHREADS_TOKEN_STORAGE_PATH=/private/data/token.json\n")
        settings = run_local.read_settings(self.file)
        self.assertNotIn("THREADS_ACCESS_TOKEN", settings)
        self.assertEqual("42", settings["THREADS_USER_ID"])

    def test_managed_settings_require_account_and_absolute_path(self):
        for extra in ("", "THREADS_USER_ID=42\nTHREADS_TOKEN_STORAGE_PATH=relative",
                      "THREADS_TOKEN_STORAGE_PATH=/private/file", "THREADS_APP_SECRET=sample"):
            self.file.write_text("THREADS_TOKEN_MANAGEMENT_ENABLED=true\nTHREADS_TOKEN_STORAGE_TYPE=file\n" + extra)
            with self.assertRaises(ValueError):
                run_local.read_settings(self.file)

    def test_shared_requires_managed_reads_without_bootstrap(self):
        config = ("THREADS_TOKEN_SHARED_ENABLED=true\nTHREADS_USER_ID=42\n"
                  "THREADS_TOKEN_MANAGEMENT_ENABLED=true\nTHREADS_TOKEN_AUTO_REFRESH_ENABLED=true\n"
                  "THREADS_TOKEN_STORAGE_TYPE=file\nTHREADS_TOKEN_STORAGE_PATH=/private/token\n")
        self.file.write_text(config)
        self.assertEqual("true", run_local.read_settings(self.file)["THREADS_TOKEN_SHARED_ENABLED"])
        for invalid in (config.replace("MANAGEMENT_ENABLED=true", "MANAGEMENT_ENABLED=false"),
                        config.replace("AUTO_REFRESH_ENABLED=true", "AUTO_REFRESH_ENABLED=false"),
                        config + "THREADS_TOKEN_KIND=short", config + "THREADS_ACCESS_TOKEN=fixture",
                        config + "THREADS_WRITE_ENABLED=true", config + "THREADS_BOOTSTRAP_SMOKE_ENABLED=true"):
            self.file.write_text(invalid)
            with self.assertRaises(ValueError):
                run_local.read_settings(self.file)

    def test_app_secret_only_forwarded_for_short_bootstrap(self):
        (self.root / "target").mkdir()
        (self.root / "target/threads-mcp-spring-ai.jar").touch()
        for kind in ("short", "long", "unknown"):
            self.file.write_text("THREADS_TOKEN_MANAGEMENT_ENABLED=true\nTHREADS_USER_ID=42\n"
                                 "THREADS_TOKEN_STORAGE_TYPE=file\nTHREADS_TOKEN_STORAGE_PATH=/private/token\n"
                                 "THREADS_ACCESS_TOKEN=fixture\nTHREADS_TOKEN_KIND=" + kind + "\n")
            with patch.object(run_local, "ROOT", self.root), patch("sys.argv", ["run_local.py", "--env-file"]), \
                    patch.dict(os.environ, {"THREADS_APP_SECRET": "fake-secret"}), patch("os.execvpe") as execute:
                run_local.main()
            _, args, env = execute.call_args.args
            self.assertNotIn("fake-secret", str(args))
            self.assertEqual(kind == "short", "THREADS_APP_SECRET" in env)
