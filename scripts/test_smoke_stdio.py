"""Exercise the smoke client's shutdown checks with a local synthetic process."""
import contextlib
import io
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import smoke_stdio

SERVER = """
import json, sys, time
tools = [{"name": "threads_" + suffix,
          "title": "Get " + suffix,
          "annotations": {"title": "Get " + suffix, "readOnlyHint": True, "destructiveHint": False,
                          "idempotentHint": True, "openWorldHint": True},
          "inputSchema": {"additionalProperties": False}}
         for suffix in ("get_profile", "get_threads", "get_thread", "get_insights", "get_my_replies", "get_replies", "get_conversation", "get_mentions", "search_posts")]
results = {1: {"protocolVersion": "2025-11-25", "serverInfo": {"version": "1.0.0"}}, 2: {"tools": tools},
           3: {"isError": True, "structuredContent": {"code": "NOT_AUTHORIZED"}}}
for line in sys.stdin:
    request = json.loads(line)
    if "id" in request:
        i = request["id"]
        if i == 172:
            assert request['method'] == 'tools/call'
            assert request['params'] == {'name':'threads_get_my_replies','arguments':{'limit':1}}
            results[i] = results[3]
        if i == 79:
            assert request['method'] == 'tools/call'
            assert request['params'] == {'name':'threads_get_trending_topics','arguments':{'countryCode':'US'}}
            error = {'code': -32602, 'message': 'Unknown tool: invalid_tool_name',
                     'data': 'Tool not found: threads_get_trending_topics'}
            print(json.dumps({'jsonrpc':'2.0','id':i,'error':error}), flush=True)
            continue
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": results[i]}), flush=True)
if sys.argv[1] == "hang":
    time.sleep(30)
if sys.argv[1] == "tail":
    print("unexpected output")
if sys.argv[1] == "error":
    sys.exit(7)
"""


class MetadataTest(unittest.TestCase):
    def test_disabled_trends_rejects_success_and_unrelated_errors(self):
        missing = dict(code=-32602, data="Tool not found: threads_get_trending_topics")
        for reply in (dict(id=79, result={}), dict(id=79, result={}, error=missing),
                      dict(id=78, error=missing), dict(id=79, error=dict(missing, code=-32603)),
                      dict(id=79, error=dict(missing, data="Invalid country"))):
            with self.subTest(reply=reply), self.assertRaises(AssertionError):
                smoke_stdio.check_disabled_trends(lambda **fields: None, lambda: reply)

    def test_exact_read_catalog(self):
        def read(name):
            title = "Read " + name
            return dict(name=name, title=title, inputSchema=dict(additionalProperties=False),
                        annotations=dict(title=title, readOnlyHint=True, destructiveHint=False,
                                         idempotentHint=True, openWorldHint=True))

        tools = [read(name) for name in sorted(smoke_stdio.READ)]
        smoke_stdio.check_catalog(dict(tools=tools))
        old = [tool for tool in tools if tool["name"] != "threads_get_my_replies"]
        smoke_stdio.check_catalog(dict(tools=old), legacy=True)
        with self.assertRaises(AssertionError):
            smoke_stdio.check_catalog(dict(tools=old))
        for listing in (dict(tools=tools[:-1]), dict(tools=tools + tools[:1]),
                        dict(tools=tools, nextCursor="next"),
                        dict(tools=tools[:-1] + [read("threads_get_unknown")]),
                        dict(tools=tools + [read("threads_check_image_connection")]),
                        dict(tools=tools + [read("threads_publish_image")])):
            with self.subTest(listing=listing), self.assertRaises(AssertionError):
                smoke_stdio.check_catalog(listing)

    def test_modes_and_annotation_types(self):
        for name, title, live, values in [
            ("threads_get_profile", "Read profile", False, (True, False, True, True)),
            ("threads_create_thread", "Create post", False, (False, False, False, True)),
            ("threads_reply_to_thread", "Reply to post", False, (False, False, False, True)),
            ("threads_bootstrap_ping", "Local ping", False, (True, False, True, False)),
            ("threads_prepare_image", "Preview image", False, (False, True, False, False)),
            ("threads_publish_image", "Publish an image on Threads", True, (False, True, False, True)),
            ("threads_publish_image", "Simulate a Threads image post", False, (False, True, False, False)),
        ]:
            keys = ("readOnlyHint", "destructiveHint", "idempotentHint", "openWorldHint")
            hints = dict(zip(keys, values), title=title)
            tool = dict(name=name, title=title, annotations=hints)
            smoke_stdio.check_metadata(tool, live=live)
            for key in keys:
                for bad in (None, not hints[key], int(hints[key]), str(hints[key]).lower()):
                    with self.subTest(name=name, live=live, key=key, bad=bad), self.assertRaisesRegex(AssertionError, key):
                        changed = dict(hints)
                        if bad is None:
                            del changed[key]
                        else:
                            changed[key] = bad
                        smoke_stdio.check_metadata(dict(tool, annotations=changed), live=live)

    def test_wrong_mode_or_missing_annotations(self):
        title = "Publish an image on Threads"
        tool = dict(name="threads_publish_image", title=title)
        with self.assertRaisesRegex(AssertionError, "annotations"):
            smoke_stdio.check_metadata(tool)
        tool["annotations"] = dict(title=title, readOnlyHint=False, destructiveHint=True,
                                   idempotentHint=False, openWorldHint=True)
        with self.assertRaisesRegex(AssertionError, "mode"):
            smoke_stdio.check_metadata(tool, live=False)
        with self.assertRaisesRegex(AssertionError, "title"):
            smoke_stdio.check_metadata(dict(tool, title=tool["name"]), live=True)


class ReadOnlyFallbackTest(unittest.TestCase):
    def test_only_read_catalog_is_requested(self):
        with patch("smoke_stdio.run_smoke") as smoke:
            smoke_stdio.main(["saved.jar", "--read-only-version", "0.8.2"])
            smoke.assert_called_once_with(Path("saved.jar"), expected_version="0.8.2")

    def test_unexpected_version_is_not_executed(self):
        with TemporaryDirectory() as root, patch("smoke_stdio.subprocess.Popen") as launch:
            jar = Path(root) / "wrong.jar"
            with ZipFile(jar, "w") as archive:
                archive.writestr("META-INF/MANIFEST.MF", "Implementation-Version: 0.8.1\n")
            with self.assertRaisesRegex(ValueError, "Expected JAR version"):
                smoke_stdio.main([str(jar), "--read-only-version", "0.8.2"])
            launch.assert_not_called()


class SmokeShutdownTest(unittest.TestCase):
    def run_child(self, mode):
        popen = subprocess.Popen

        def launch(command, **kwargs):
            self.child = popen([sys.executable, "-I", "-c", SERVER, mode], **kwargs)
            return self.child

        self.output = io.StringIO()
        with TemporaryDirectory() as directory, patch.object(smoke_stdio.subprocess, "Popen", launch), \
                patch.object(smoke_stdio, "EXIT_TIMEOUT", 1), contextlib.redirect_stdout(self.output):
            jar = Path(directory) / "fixture.jar"
            version = "2.0.0" if mode == "mismatch" else "1.0.0"
            with ZipFile(jar, "w") as archive:
                archive.writestr("META-INF/MANIFEST.MF", f"Implementation-Version: {version}\r\n\r\n")
            smoke_stdio.run_smoke(jar)

    def test_version_mismatch(self):
        with self.assertRaisesRegex(AssertionError, "server version differs"):
            self.run_child("mismatch")
        self.assertNotIn("PASS:", self.output.getvalue())
        self.assertIsNotNone(self.child.poll())

    def test_clean_exit(self):
        self.run_child("ok")
        self.assertIn("PASS:", self.output.getvalue())
        self.assertEqual(self.child.returncode, 0)

    def test_failed_exit_never_passes(self):
        for mode, error, message in (("error", RuntimeError, "status 7"),
                                     ("tail", RuntimeError, "trailing output"),
                                     ("hang", TimeoutError, "did not exit")):
            with self.subTest(mode=mode):
                with self.assertRaisesRegex(error, message):
                    self.run_child(mode)
                self.assertNotIn("PASS:", self.output.getvalue())
                self.assertIsNotNone(self.child.poll())
