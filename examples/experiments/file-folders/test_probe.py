"""Local JSON-RPC client. Use only a temporary home and synthetic PNGs."""
import json
import os
from pathlib import Path
import select
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from package_probe import NAME, ZIP


def test(root, forms):
    with ZipFile(ZIP) as archive:
        server = json.loads(archive.read("mcp.json"))["mcpServers"][NAME]
        archive.extractall(root)
    folder, other, outside = [root / ("Threads Test 4 " + n) for n in ("A", "B", "Backup")]
    for directory in (folder, other, outside):
        directory.mkdir(mode=0o700)
    a, b, copy = [p / "same.png" for p in (folder, other, outside)]
    for png, label in zip((a, b, copy), "ABA"):
        png.write_bytes((ZIP.parent / f"threads-test4-{label}.png").read_bytes())
    config = root / ".threads-file-test4" / "folders.txt"
    config.parent.mkdir(mode=0o700)

    def allow(*paths):
        config.write_text("".join(str(p) + "\n" for p in paths))
        config.chmod(0o600)
    allow(folder, other)
    args = [s.replace("${PLUGIN_ROOT}", str(root)) for s in server["args"]]
    child = subprocess.Popen([server["command"], f"-Duser.home={root}", *args], cwd=root,
                             env={"HOME": str(root), "PATH": os.environ["PATH"]},
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             stderr=subprocess.PIPE, text=True)

    def send(**fields):
        child.stdin.write(json.dumps(dict(jsonrpc="2.0", **fields)) + "\n")
        child.stdin.flush()

    def receive():
        assert select.select([child.stdout], [], [], 12)[0], "No response"
        line = child.stdout.readline()
        data = json.loads(line)
        if data.get("method") != "elicitation/create":
            assert str(root) not in line and "same.png" not in line and "fixture-private" not in line
        return data

    calls = 0
    prompts = set()

    def check(path, expected, action="accept", confirm=True, dimensions=None, change=None):
        nonlocal calls
        calls += 1
        args = path if isinstance(path, dict) else {"path": str(path)}
        send(id=calls + 2, method="tools/call", params={"name": "threads_folder_png_probe", "arguments": args})
        packet = receive()
        if action:
            assert packet.get("method") == "elicitation/create", (calls, packet.keys())
            fields = packet["params"]
            assert str(path) in fields["message"] and fields["message"] not in prompts
            prompts.add(fields["message"])
            assert "default" not in fields["requestedSchema"]["properties"]["confirm"]
            answer = dict(action=action)
            if action == "accept":
                answer["content"] = {"confirm": confirm}
            if change:
                change()
            send(id=packet["id"], result=answer)
            packet = receive()
        assert packet["id"] == calls + 2
        result = packet.get("result", {})
        if expected is None:
            assert result.get("isError") or "error" in packet
            return
        assert result["content"][0]["text"] == expected, (calls, result.get("content"))
        if dimensions:
            assert not result.get("isError")
            assert result["structuredContent"] == dict(format="PNG", sizeBytes=path.stat().st_size,
                                                       width=dimensions[0], height=dimensions[1])
        else:
            assert result["isError"] and not result.get("structuredContent")

    try:
        send(id=1, method="initialize", params=dict(protocolVersion="2025-11-25",
             capabilities={"elicitation": {"form": {}}} if forms else {},
             clientInfo=dict(name="fixture", version="1")))
        assert "result" in receive()
        send(method="notifications/initialized", params={})
        send(id=2, method="tools/list", params={})
        tool, = receive()["result"]["tools"]
        assert tool["name"] == "threads_folder_png_probe"
        assert set(tool["inputSchema"]["properties"]) == {"path"}
        if not forms:
            check(a, "FORM_UNAVAILABLE", None)
        else:
            check(a, "PNG_HEADER_OK", dimensions=(640, 360))
            check(b, "PNG_HEADER_OK", dimensions=(520, 420))
            check(copy, "PATH_NOT_ALLOWED", None)
            check(a, "FILE_UNAVAILABLE", change=lambda: allow(other))
            check(a, "PATH_NOT_ALLOWED", None)
            check(b, "PNG_HEADER_OK", dimensions=(520, 420))
            allow(outside)
            check(copy, "PNG_HEADER_OK", dimensions=(640, 360))
            check(b, "PATH_NOT_ALLOWED", None)
            for bad in ((), (folder, folder), (folder, other, outside), (root,), (root / ".hidden",),
                        (folder / "child",), ("relative",), (folder, root / "Missing")):
                allow(*bad)
                check(a, "FOLDERS_UNAVAILABLE", None)
            allow(folder, other)
            config.chmod(0o644)
            check(a, "FOLDERS_UNAVAILABLE", None)
            config.unlink()
            check(a, "FOLDERS_UNAVAILABLE", None)
            config.symlink_to(a)
            check(a, "FOLDERS_UNAVAILABLE", None)
            config.unlink()
            allow(folder, other)
            check(a, "DECLINED", "decline")
            check(b, "CANCELLED", "cancel")
            check(a, "NOT_CONFIRMED", confirm=False)
            check(folder / "missing.png", "DECLINED", "decline")
            check(folder / "missing.png", "FILE_UNAVAILABLE")
            for name in ("../a.png", "sub/other.png", ".hidden.png", "a\u202eb.png", "a\nb.png", "a.jpg"):
                check(str(folder) + "/" + name, "PATH_NOT_ALLOWED", None)
            check(root / a.name, "PATH_NOT_ALLOWED", None)
            check("https://example.invalid/a.png", "PATH_NOT_ALLOWED", None)
            check({"path": str(a), "fixture-private": True}, None, None)
            check({}, None, None)
            item = folder / "fixture-private.png"
            item.symlink_to(a)
            check(item, "FILE_UNAVAILABLE")
            item.unlink()
            os.link(a, item)
            check(item, "FILE_UNAVAILABLE")
            item.unlink()
            os.mkfifo(item)
            check(item, "FILE_UNAVAILABLE")
            item.unlink()
            item.write_bytes(b"\xff\xd8\xff")
            check(item, "INVALID_PNG")
            data = bytearray(a.read_bytes())
            data[32] ^= 1
            item.write_bytes(data)
            check(item, "INVALID_PNG")
            import zlib
            data[16:20] = (4097).to_bytes(4, "big")
            data[29:33] = zlib.crc32(data[12:29]).to_bytes(4, "big")
            item.write_bytes(data)
            check(item, "DIMENSIONS_NOT_ALLOWED")
            with item.open("wb") as stream:
                stream.truncate(8_000_001)
            check(item, "FILE_TOO_LARGE")
            folder.chmod(0o755)
            check(b, "FOLDERS_UNAVAILABLE", None)
            folder.chmod(0o700)
            check(a, "PNG_HEADER_OK", dimensions=(640, 360))
            moved = root / "moved"
            folder.rename(moved)
            folder.symlink_to(moved)
            check(a, "FOLDERS_UNAVAILABLE", None)
        child.stdin.close()
        assert child.wait(timeout=10) == 0
        assert not child.stdout.read().strip()
        stderr = child.stderr.read()
        assert str(root) not in stderr and "fixture-private" not in stderr and "same.png" not in stderr
        print(f"PASS: forms={forms}, {calls} calls, {len(prompts)} distinct prompts, clean exit")
    finally:
        if child.poll() is None:
            child.kill()
            child.wait()


if __name__ == "__main__":
    for enabled in (True, False):
        with TemporaryDirectory() as temp:
            test(Path(temp).resolve(), enabled)
