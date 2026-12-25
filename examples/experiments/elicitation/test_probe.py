"""Black-box checks against the packaged STDIO server. No Threads credentials."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import select
import subprocess
import tempfile
import unittest
from zipfile import ZipFile

from package_probe import NAME, ZIP

TOOL = "threads_demo_confirm"


@contextmanager
def session(capabilities, disconnect=False):
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp) / "probe with spaces"
        with ZipFile(ZIP) as archive:
            archive.extractall(root)
        server = json.loads((root / "mcp.json").read_bytes())["mcpServers"][NAME]
        command = [server["command"], "-Duser.home=" + temp]
        command += [a.replace("${PLUGIN_ROOT}", str(root)) for a in server["args"]]
        with subprocess.Popen(command, cwd=root, env={"PATH": os.environ["PATH"], "HOME": temp},
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL, text=True) as proc:
            def send(**fields):
                print(json.dumps(dict(jsonrpc="2.0", **fields)), file=proc.stdin, flush=True)

            def read():
                if not select.select([proc.stdout], [], [], 12)[0]:
                    raise TimeoutError("Missing server message")
                return json.loads(proc.stdout.readline())

            def call(number, scenario):
                send(id=number, method="tools/call",
                     params=dict(name=TOOL, arguments={"scenario": scenario}))
                return read()

            try:
                send(id=1, method="initialize", params=dict(protocolVersion="2025-11-25",
                     capabilities=capabilities, clientInfo=dict(name="offline", version="1")))
                assert read()["result"]["serverInfo"]["name"] == NAME
                send(method="notifications/initialized", params={})
                send(id=2, method="tools/list", params={})
                tools = read()["result"]["tools"]
                assert [t["name"] for t in tools] == [TOOL]
                assert list(tools[0]["inputSchema"]["properties"]) == ["scenario"]
                yield call, send, read
            finally:
                proc.stdin.close()
                try:
                    proc.wait(timeout=105 if disconnect else 5)
                    if disconnect and "SIMULATED_ONLY" in proc.stdout.read():
                        raise AssertionError("Disconnected request was accepted")
                except subprocess.TimeoutExpired:
                    proc.kill()
                    raise


class Probe(unittest.TestCase):
    def result(self, answer, number, expected):
        self.assertEqual(answer["id"], number)
        self.assertEqual(answer["result"]["content"][0]["text"].strip('"'), expected)

    def test_unsupported(self):
        for capabilities in [{}, {"elicitation": {"url": {}}}]:
            with session(capabilities) as (call, _, _):
                self.result(call(3, "post"), 3, "FORM_UNAVAILABLE")

    def test_disconnect_before_decision(self):
        with session({"elicitation": {"form": {}}}, disconnect=True) as (call, _, _):
            self.assertEqual(call(3, "post")["method"], "elicitation/create")

    def test_overlapping_confirmation(self):
        with session({"elicitation": {"form": {}}}) as (call, send, read):
            form = call(3, "reply")
            self.assertEqual(form["method"], "elicitation/create")
            self.result(call(4, "post"), 4, "BUSY")
            send(id=form["id"], result=dict(action="cancel"))
            self.result(read(), 3, "CANCELLED")

    def test_per_call_confirmation(self):
        with session({"elicitation": {"form": {}}}) as (call, send, read):
            self.result(call(3, "unknown"), 3, "INVALID_SCENARIO")
            seen = set()
            for i, (scenario, action, content, expected) in enumerate([
                ("post", "decline", None, "DECLINED"),
                ("post", "cancel", None, "CANCELLED"),
                ("reply", "accept", {}, "NOT_CONFIRMED"),
                ("comment", "accept", {"confirm": False}, "NOT_CONFIRMED"),
                ("post", "accept", {"confirm": "true"}, "NOT_CONFIRMED"),
                ("post", "accept", {"confirm": True, "extra": 1}, "NOT_CONFIRMED"),
                ("long", "accept", {"confirm": True}, "SIMULATED_ONLY"),
                ("post", "accept", {"confirm": True}, "SIMULATED_ONLY"),
                ("post", "decline", None, "DECLINED"),
            ], start=4):
                request = call(i, scenario)
                self.assertEqual(request.get("method"), "elicitation/create", request)
                params = request["params"]
                self.assertEqual(params["requestedSchema"]["required"], ["confirm"])
                message = params["message"]
                self.assertIn("@threads_demo", message)
                self.assertIn({"post": "Привет", "long": "КОНЕЦ-73", "reply": "ID 42",
                               "comment": "ID 73"}[scenario], message)
                self.assertNotIn(message, seen)
                seen.add(message)
                send(id=request["id"], result=dict(action=action, content=content))
                self.result(read(), i, expected)


if __name__ == "__main__":
    unittest.main()
