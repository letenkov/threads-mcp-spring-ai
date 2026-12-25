"""Run the packaged plugin over STDIO with synthetic arguments only."""
from hashlib import sha256
import json
import os
from pathlib import Path
import select
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from package_probe import NAME, ZIP, PNG

MARKER = "fixture-secret-791"



def test(root, alternate=False):
    with ZipFile(ZIP) as archive:
        server = json.loads(archive.read("mcp.json"))["mcpServers"][NAME]
        archive.extractall(root)
    args = [s.replace("${PLUGIN_ROOT}", root) for s in server["args"]]
    path = PNG
    if alternate:
        # Exercise tampering without touching the actual fixture or ZIP.
        path = Path(root).resolve() / MARKER / PNG.name
        path.parent.mkdir()
        args[0] = "-Dprobe.pathHash=" + sha256(str(path).encode()).hexdigest()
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
            assert MARKER not in line and str(path) not in line, "Input leaked in response"
            response = json.loads(line)
            assert response["id"] == number
            return response

    try:
        send("initialize", dict(protocolVersion="2025-11-25", capabilities={},
             clientInfo=dict(name="fixture", version="1")), 1)["result"]
        send("notifications/initialized", {})
        tool, = send("tools/list", {}, 2)["result"]["tools"]
        assert tool["name"] == "threads_file_path_probe"
        assert tool["inputSchema"]["required"] == ["path"]
        assert set(tool["inputSchema"]["properties"]) == {"path"}
        assert "openai/fileParams" not in tool.get("_meta", {})
        calls = 0

        def check(arguments, code=None):
            nonlocal calls
            calls += 1
            reply = send("tools/call", dict(name=tool["name"], arguments=arguments), calls + 2)
            result = reply.get("result", {})
            if code is None:
                assert "error" in reply or result.get("isError")
                return
            assert result["content"][0]["text"] == code, result.get("content")
            if code == "PNG_VERIFIED":
                assert not result.get("isError")
                assert result["structuredContent"] == dict(format="PNG", sizeBytes=PNG.stat().st_size,
                                                           width=640, height=360)
            else:
                assert result["isError"] and not result.get("structuredContent")

        valid = dict(path=str(path))
        if not alternate:
            check(valid, "PNG_VERIFIED")
            check(dict(path="/tmp/" + MARKER), "PATH_NOT_ALLOWED")
            check(dict(path=str(path.parent) + "/../target/" + path.name), "PATH_NOT_ALLOWED")
            check(dict(path="https://example.invalid/" + MARKER), "INVALID_PATH")
            check(dict(path=PNG.name), "INVALID_PATH")
            check({})
            check(dict(path=1))
            check(dict(valid, extra=MARKER))
            check(valid, "PNG_VERIFIED")
        else:
            check(valid, "FILE_UNAVAILABLE")
            path.symlink_to(PNG)
            check(valid, "FILE_NOT_ALLOWED")
            path.unlink()
            path.write_bytes(b"x" * 65537)
            check(valid, "FILE_NOT_ALLOWED")
            path.write_bytes(PNG.read_bytes()[:-1])
            check(valid, "FILE_MISMATCH")
            path.write_bytes(PNG.read_bytes())
            check(valid, "PNG_VERIFIED")
            link = path.with_name("second")
            os.link(path, link)
            check(valid, "FILE_NOT_ALLOWED")
            link.unlink()
            moved = path.parent.with_name("moved")
            path.parent.rename(moved)
            path.parent.symlink_to(moved)
            check(valid, "FILE_UNAVAILABLE")
        child.stdin.close()
        assert child.wait(timeout=10) == 0
        assert not child.stdout.read().strip()
        stderr = child.stderr.read()
        assert MARKER not in stderr and str(path) not in stderr
        print(f"PASS: ZIP, tools/list, {calls} calls, no fixture values echoed, clean exit")
    finally:
        if child.poll() is None:
            child.kill()
            child.wait()


if __name__ == "__main__":
    with TemporaryDirectory() as root:
        test(root)
    with TemporaryDirectory() as root:
        test(root, alternate=True)
