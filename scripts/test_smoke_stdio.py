"""Exercise the smoke client's shutdown checks with a local synthetic process."""
import contextlib
import io
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

import smoke_stdio

SERVER = """
import json, sys, time
tools = [{"name": "threads_get_" + suffix,
          "annotations": {"readOnlyHint": True, "idempotentHint": True},
          "inputSchema": {"additionalProperties": False}}
         for suffix in ("profile", "threads", "thread", "insights", "replies", "conversation")]
results = {1: {"protocolVersion": "2025-11-25"}, 2: {"tools": tools},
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
        with patch.object(smoke_stdio.subprocess, "Popen", launch), \
                patch.object(smoke_stdio, "EXIT_TIMEOUT", 1), contextlib.redirect_stdout(self.output):
            smoke_stdio.run_smoke(Path(__file__))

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
