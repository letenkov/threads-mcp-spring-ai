import json
import os
from pathlib import Path
import select
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile
from unittest.mock import patch

import run_local


@unittest.skipUnless(os.name == "posix", "POSIX launcher")
class ProfileTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name).resolve()
        self.root = self.home / "checkout"
        (self.root / "target").mkdir(parents=True)
        self.jar = self.root / "target/threads-mcp-spring-ai.jar"
        with ZipFile(self.jar, "w") as archive:
            archive.writestr("META-INF/MANIFEST.MF", "Threads-Profile-CLI: 1\n")
        self.launcher = self.root / "scripts/run_local.py"
        self.launcher.parent.mkdir()
        shutil.copyfile(run_local.__file__, self.launcher)
        self.private(self.root / ".env", "THREADS_ACCESS_TOKEN=fallback\n")
        env = patch.dict(os.environ, {"HOME": str(self.home), "PATH": os.environ["PATH"],
                                      "THREADS_ACCESS_TOKEN": "fallback", "THREADS_WRITE_ENABLED": "true",
                                      "THREADS_APP_SECRET": "hidden"}, clear=True)
        env.start()
        self.addCleanup(env.stop)
        self.base = self.home / ".threads-mcp"
        self.base.mkdir(mode=0o700)
        (self.base / "profiles").mkdir(mode=0o700)
        self.work = self.profile("work", "42")
        self.config = self.work / "config.json"

    def private(self, path, text):
        path.write_text(text, encoding="utf-8")
        path.chmod(0o600)

    def profile(self, name, user):
        directory = self.base / "profiles" / name
        directory.mkdir(mode=0o700)
        self.private(directory / "config.json", json.dumps({"userId": user}))
        return directory

    def launch(self, *args, rejected=False):
        with patch.object(run_local, "ROOT", self.root), patch("os.execvpe") as execute, \
                patch("sys.argv", ["run_local.py", *args]):
            if rejected:
                with self.assertRaises(SystemExit) as caught:
                    run_local.main()
                self.assertNotIn("hidden", str(caught.exception))
                execute.assert_not_called()
                return
            run_local.main()
        return execute.call_args.args[2]

    def reject(self):
        with self.assertRaises((ValueError, OSError)):
            run_local.profile_settings("work")

    def test_default_and_explicit_profiles_delegate_without_global_credentials(self):
        os.environ.update(THREADS_PROFILE_DEFAULT_ACCESS_TOKEN="first", THREADS_PROFILE_WORK_ACCESS_TOKEN="second")
        for args, selected in [((), "default"), (("--profile", "work"), "work")]:
            with patch.object(run_local, "ROOT", self.root), patch("os.execvpe") as execute, \
                    patch("sys.argv", ["run_local.py", *args]):
                run_local.main()
            _, command, env = execute.call_args.args
            self.assertEqual(["--profile", selected], command[-2:])
            keys = [k for k in env if k.startswith("THREADS_")]
            self.assertEqual(["THREADS_PROFILE_" + selected.upper() + "_ACCESS_TOKEN"], keys)
        self.jar.write_bytes(b"bad")
        self.launch(rejected=True)

    def test_reject_incompatible_manifest_before_exec(self):
        for marker in ("", "Threads-Profile-CLI: 2", "Threads-Profile-CLI: 1\nThreads-Profile-CLI: 1",
                       "Manifest-Version: 1.0\n\nName: file\nThreads-Profile-CLI: 1"):
            with self.subTest(marker=marker):
                with ZipFile(self.jar, "w") as archive:
                    archive.writestr("META-INF/MANIFEST.MF", marker + "\n")
                self.launch(rejected=True)
                self.launch("--profile", "work", rejected=True)

    def test_reject_corrupt_entry_even_with_supported_manifest(self):
        with ZipFile(self.jar, "a") as archive:
            archive.writestr("fixture.class", b"fixture-data")
        self.jar.write_bytes(self.jar.read_bytes().replace(b"fixture-data", b"damaged-data"))
        self.launch("--profile", "work", rejected=True)

    def test_managed_launch_filters_unrelated_environment(self):
        os.environ.update(THREADS_PROFILE_WORK_LONG_TOKEN="second",
                          THREADS_PROFILE_WORK_TOKEN_ISSUED_AT="2026-01-01T00:00:00Z",
                          THREADS_PROFILE_WORK_TOKEN_EXPIRES_AT="2026-02-01T00:00:00Z",
                          THREADS_PROFILE_WORK_OTHER_LONG_TOKEN="unrelated",
                          THREADS_PROFILE_DEFAULT_LONG_TOKEN="first",
                          JAVA_TOOL_OPTIONS="unrelated", SPRING_PROFILES_ACTIVE="streamable-http")
        env = self.launch("--profile", "work")
        self.assertEqual({"PATH", "HOME", "THREADS_PROFILE_WORK_LONG_TOKEN",
                          "THREADS_PROFILE_WORK_TOKEN_ISSUED_AT", "THREADS_PROFILE_WORK_TOKEN_EXPIRES_AT"}, set(env))

    def test_import_and_restart_are_scoped(self):
        self.reject()
        os.environ["THREADS_PROFILE_WORK_LONG_TOKEN"] = "sample"
        settings = run_local.profile_settings("work")
        self.assertEqual("sample", settings["THREADS_ACCESS_TOKEN"])
        self.assertEqual("long", settings["THREADS_TOKEN_KIND"])
        self.assertEqual("false", settings["THREADS_WRITE_ENABLED"])
        self.assertEqual("false", settings["THREADS_TOKEN_AUTO_REFRESH_ENABLED"])
        self.assertEqual(str(self.work / "token.json"), settings["THREADS_TOKEN_STORAGE_PATH"])
        self.private(self.work / "token.json", "synthetic-store")
        restart = run_local.profile_settings("work")
        self.assertNotIn("THREADS_ACCESS_TOKEN", restart)
        self.assertNotIn("THREADS_TOKEN_KIND", restart)
        self.assertNotIn("THREADS_APP_SECRET", restart)
        self.assertEqual("fallback", self.launch("--env-file")["THREADS_ACCESS_TOKEN"])

    def test_manual_requires_dedicated_token(self):
        self.private(self.config, '{"userId":"42","tokenMode":"manual","writeEnabled":true,"application":"default"}')
        os.environ["THREADS_PROFILE_PERSONAL_ACCESS_TOKEN"] = "hidden"
        self.reject()
        os.environ["THREADS_PROFILE_WORK_ACCESS_TOKEN"] = "sample"
        env = run_local.profile_settings("work")
        self.assertEqual("sample", env["THREADS_ACCESS_TOKEN"])
        self.assertEqual("true", env["THREADS_WRITE_ENABLED"])
        self.assertFalse(any("PROFILE_" in k or "TRENDS" in k or "STORAGE" in k for k in env))
        self.private(self.config, '{"userId":"42","tokenMode":"manual","autoRefresh":true}')
        self.reject()

    def test_trends_are_explicit_and_profile_scoped(self):
        os.environ.update(THREADS_PROFILE_WORK_ACCESS_TOKEN="sample", THREADS_TRENDING_ENABLED="true",
                          THREADS_TRENDING_APPLICATION="foreign")
        config = dict(userId="42", tokenMode="manual")
        self.private(self.config, json.dumps(config))
        env = run_local.profile_settings("work")
        self.assertNotIn("THREADS_TRENDING_ENABLED", env)
        self.assertNotIn("THREADS_TRENDING_APPLICATION", env)
        for extra, expected in [({}, "work"), ({"application": "studio"}, "studio")]:
            self.private(self.config, json.dumps(dict(config, trendingEnabled=True, **extra)))
            env = run_local.profile_settings("work")
            self.assertEqual("true", env["THREADS_TRENDING_ENABLED"])
            self.assertEqual(expected, env["THREADS_TRENDING_APPLICATION"])
        for invalid in ("true", 1, None):
            self.private(self.config, json.dumps(dict(config, trendingEnabled=invalid)))
            self.reject()

    def test_trends_env_file(self):
        self.private(self.root / ".env", "THREADS_ACCESS_TOKEN=sample\nTHREADS_TRENDING_ENABLED=true\n")
        self.assertEqual("true", self.launch("--env-file")["THREADS_TRENDING_ENABLED"])
        self.private(self.root / ".env", "THREADS_ACCESS_TOKEN=sample\nTHREADS_TRENDING_ENABLED=1\n")
        self.launch("--env-file", rejected=True)

    def test_auto_refresh_import_needs_dates(self):
        self.private(self.config, '{"userId":"42","autoRefresh":true}')
        os.environ["THREADS_PROFILE_WORK_LONG_TOKEN"] = "sample"
        self.reject()
        os.environ["THREADS_PROFILE_WORK_TOKEN_ISSUED_AT"] = "2026-01-01T00:00:00Z"
        self.reject()
        os.environ["THREADS_PROFILE_WORK_TOKEN_EXPIRES_AT"] = "2026-02-01T00:00:00Z"
        env = run_local.profile_settings("work")
        self.assertEqual("true", env["THREADS_TOKEN_AUTO_REFRESH_ENABLED"])
        self.assertEqual("2026-02-01T00:00:00Z", env["THREADS_TOKEN_EXPIRES_AT"])

    def test_missing_and_invalid_profiles_never_fall_back(self):
        for name in ("", ".", "..", "Work", "hidden/../work", "/hidden", "a" * 33):
            self.launch("--profile", name, rejected=True)
        self.launch("--profile", rejected=True)
        self.launch("--profile", "work", "--write", rejected=True)
        self.launch("--unknown", "hidden", rejected=True)
        self.config.unlink()
        self.reject()

    def test_shared_java_profile_contract(self):
        cases = Path(__file__).resolve().parents[1] / "src/test/resources/fixtures/local-profiles.json"
        # Exclude first-import requirements so this test isolates the settings contract.
        self.private(self.work / "token.json", "{}")
        with patch.dict(os.environ, {"THREADS_PROFILE_WORK_ACCESS_TOKEN": "fixture"}):
            for case in json.loads(cases.read_text(encoding="utf-8")):
                with self.subTest(case=case["case"]):
                    self.private(self.config, case["json"])
                    if "expected" not in case:
                        with self.assertRaises(ValueError):
                            run_local.profile_settings("work")
                        continue
                    run_local.profile_settings("work")
                    config = run_local.profile_config(self.work)
                    self.assertEqual(case["expected"], [
                        config["userId"], config.get("tokenMode", "managed"), config.get("application"),
                        config.get("writeEnabled", False), config.get("autoRefresh", False),
                        config.get("trendingEnabled", False)])
        for size in (8192, 8193):
            self.private(self.config, '{"userId":"42"}'.ljust(size))
            if size == 8192:
                self.assertEqual("42", run_local.profile_config(self.work)["userId"])
            else:
                with self.assertRaises(ValueError):
                    run_local.profile_config(self.work)

    def test_strict_json(self):
        os.environ["THREADS_PROFILE_WORK_LONG_TOKEN"] = "sample"
        for raw in ('[]', '{', '{}', '{"userId":42}', '{"userId":"١"}', '{"userId":"1","userId":"2"}',
                    '{"userId":"42","writeEnabled":"false"}', '{"userId":"42","autoRefresh":1}',
                    '{"userId":"42","tokenMode":"unknown"}', '{"userId":"42","application":"../hidden"}',
                    '{"userId":"42","token":"hidden"}', '{"userId":"42"}' + ' ' * 8192):
            with self.subTest(raw=raw[:40]):
                self.private(self.config, raw)
                self.reject()

    def test_unsafe_permissions_and_links(self):
        token = self.work / "token.json"
        self.private(token, "synthetic")
        for path in (self.config, token, self.work, self.work.parent, self.base):
            mode = path.stat().st_mode & 0o777
            path.chmod(mode | 0o040)
            self.reject()
            path.chmod(mode)
            other = path.with_name("hidden")
            path.rename(other)
            path.symlink_to(other)
            self.reject()
            path.unlink()
            other.rename(path)
        os.link(token, self.home / "alias")
        self.reject()

    def test_two_simultaneous_launchers_pass_only_their_own_store(self):
        personal = self.profile("personal", "73")
        for directory in (self.work, personal):
            self.private(directory / "token.json", "synthetic")
        # A local Java stand-in waits for stdin so both launches must coexist.
        stub = self.home / "java"
        stub.write_text('#!/bin/sh\n'
                        'test -z "$THREADS_ACCESS_TOKEN$THREADS_APP_SECRET" || exit 1\n'
                        'echo "$3:$4"\n'
                        'read line\n')
        stub.chmod(0o700)
        env = dict(os.environ, PATH=str(self.home))
        children = []
        try:
            for directory in (self.work, personal):
                children.append(subprocess.Popen(
                    [sys.executable, "-I", str(self.launcher), "--profile", directory.name],
                    stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, env=env))
            for child in children:
                self.assertTrue(select.select([child.stdout], [], [], 10)[0])
            self.assertTrue(all(child.poll() is None for child in children))
            for child, directory, user in zip(children, (self.work, personal), ("42", "73")):
                out, err = child.communicate("done\n", timeout=10)
                self.assertEqual(0, child.returncode, err)
                self.assertEqual(f"--profile:{directory.name}\n", out)
        finally:
            for child in children:
                if child.poll() is None:
                    child.kill()
                child.communicate()
