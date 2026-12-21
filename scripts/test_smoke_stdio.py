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
tools = [{"name": "threads_get_" + suffix,
          "annotations": {"readOnlyHint": True, "idempotentHint": True},
          "inputSchema": {"additionalProperties": False}}
         for suffix in ("profile", "threads", "thread", "insights", "replies", "conversation")]
results = {1: {"protocolVersion": "2025-11-25", "serverInfo": {"version": "1.0.0"}}, 2: {"tools": tools},
           3: {"isError": True, "structuredContent": {"code": "NOT_AUTHORIZED"}}}
for line in sys.stdin:
    request = json.loads(line)
    if "id" in request:
        i = request["id"]
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": results[i]}), flush=True)
if sys.argv[1] == "hang":
    time.sleep(30)
if sys.argv[1] == "tail":
    print("unexpected output")
if sys.argv[1] == "error":
    sys.exit(7)
"""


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
