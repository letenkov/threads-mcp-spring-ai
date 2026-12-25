"""Run the packaged plugin over STDIO with synthetic arguments only."""
import json
import os
from pathlib import Path
import select
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from package_probe import NAME, ZIP

MARKER = "fixture-secret-791"
BASE = {"file_id": MARKER, "download_url": "https://example.invalid/" + MARKER}


def test(root):
    with ZipFile(ZIP) as archive:
        server = json.loads(archive.read("mcp.json"))["mcpServers"][NAME]
        archive.extractall(root)
    args = [s.replace("${PLUGIN_ROOT}", root) for s in server["args"]]
    child = subprocess.Popen([server["command"], *args], cwd=root,
                             env={"HOME": root, "PATH": os.environ["PATH"]},
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             stderr=subprocess.PIPE, text=True)

    def send(method, params, number=None):
        data = dict(jsonrpc="2.0", method=method, params=params)
        if number is not None:
            data["id"] = number
        child.stdin.write(json.dumps(data) + "\n")
        child.stdin.flush()
        if number is not None:
            assert select.select([child.stdout], [], [], 15)[0], "No response"
            line = child.stdout.readline()
            assert MARKER not in line, "Input leaked in response"
            response = json.loads(line)
            assert response["id"] == number
            return response

    try:
        send("initialize", dict(protocolVersion="2025-11-25", capabilities={},
             clientInfo=dict(name="fixture", version="1")), 1)["result"]
        send("notifications/initialized", {})
        tool, = send("tools/list", {}, 2)["result"]["tools"]
        assert tool["name"] == "threads_file_probe"
        assert tool["_meta"]["openai/fileParams"] == ["file"]
        schema = tool["inputSchema"]
        assert schema["required"] == ["file"]
        file = schema["properties"]["file"]
        assert set(file["properties"]) == set(BASE) | {"file_name", "mime_type"}
        assert set(file["required"]) == set(BASE)
        cases = [
            ({"file": BASE}, (False, False)),
            ({"file": dict(BASE, mime_type=MARKER, file_name=MARKER)}, (True, True)),
            ({"file": dict(BASE, file_name=MARKER)}, (True, False)),
            ({}, None), ({"file": {"file_id": MARKER}}, None),
            ({"file": {"download_url": MARKER}}, None),
            ({"file": dict(BASE, file_id=" ")}, None),
            ({"file": dict(BASE, file_name=42)}, None),
            ({"file": dict(BASE, path=MARKER)}, None),
            ({"file": BASE, MARKER: MARKER}, None),
            ({"file": [BASE]}, None)]
        for number, (arguments, expected) in enumerate(cases, 3):
            reply = send("tools/call", dict(name=tool["name"], arguments=arguments), number)
            result = reply.get("result", {})
            if expected is None:
                assert "error" in reply or result.get("isError"), number
            else:
                assert not result.get("isError")
                assert result["content"][0]["text"] == "FILE_FIELDS_PRESENT"
                assert result["structuredContent"] == dict(hasFileId=True, hasDownloadUrl=True,
                    hasFileName=expected[0], hasMimeType=expected[1])
        child.stdin.close()
        assert child.wait(timeout=10) == 0
        assert not child.stdout.read().strip()
        assert MARKER not in child.stderr.read(), "Input leaked to stderr"
        print(f"PASS: ZIP, tools/list, {len(cases)} calls, no fixture values echoed, clean exit")
    finally:
        if child.poll() is None:
            child.kill()
            child.wait()


if __name__ == "__main__":
    with TemporaryDirectory() as root:
        test(root)
