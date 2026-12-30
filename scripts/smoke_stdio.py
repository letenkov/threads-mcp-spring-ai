#!/usr/bin/env python3
"""Dependency-free local JSON-RPC smoke test. Never calls Meta."""
from email.parser import BytesHeaderParser
from pathlib import Path
from zipfile import ZipFile
import json
import os
import queue
import subprocess
import argparse
import sys
import tempfile
import threading
import time

EOF_MARKER = object()
EXIT_TIMEOUT = 5
OUTGOING = "threads_get_my_replies"
TRENDS_REQUEST_ID = 79
TRENDS = "threads_get_trending_topics"


READ = {"threads_get_" + suffix for suffix in ("profile", "threads", "thread", "insights", "my_replies", "replies", "conversation", "mentions")}
READ.add("threads_search_posts")


def check_catalog(listing, extras=(), *, live=False, legacy=False):
    tools = listing.get("tools")
    if not isinstance(tools, list) or listing.get("nextCursor") is not None:
        raise AssertionError("Expected one complete tools/list response")
    names = {tool["name"] for tool in tools}
    reads = READ - {OUTGOING} if legacy else READ
    if names != reads.union(extras) or len(names) != len(tools):
        raise AssertionError(f"Unexpected catalog: {names}")
    for tool in tools:
        check_metadata(tool, live=live)
        if tool["inputSchema"].get("additionalProperties") is not False:
            raise AssertionError("Tool accepts unexpected arguments")
        if "token" in json.dumps(tool["inputSchema"]).lower():
            raise AssertionError("Unexpected credential parameter")
    return tools


def check_metadata(tool, *, live=False):
    """Check the wire contract shared by the standalone and Desktop catalogs."""
    name = tool["name"]
    hints = tool.get("annotations")
    if not isinstance(hints, dict):
        raise AssertionError(f"Missing annotations for {name}")
    title = tool.get("title")
    if not isinstance(title, str) or not title.strip() or title == name or hints.get("title") != title:
        raise AssertionError(f"Invalid display title for {name}")
    read = name in READ or name in ("threads_bootstrap_ping", TRENDS)
    image = name in ("threads_prepare_image", "threads_publish_image")
    external = name not in ("threads_bootstrap_ping", "threads_prepare_image")
    if name == "threads_publish_image":
        external = live
        expected = "Publish an image on Threads" if live else "Simulate a Threads image post"
        if title != expected:
            raise AssertionError("Wrong image mode in display title")
    for key, value in (("readOnlyHint", read), ("destructiveHint", image),
                       ("idempotentHint", read), ("openWorldHint", external)):
        # Identity excludes 0 and 1, which compare equal to booleans in Python.
        if hints.get(key) is not value:
            raise AssertionError(f"Unexpected {key} for {name}")


def check_disabled_trends(send, receive):
    """Probe the standard catalog with valid input to rule out argument rejection."""
    name = TRENDS
    send(id=TRENDS_REQUEST_ID, method="tools/call", params={"name": name, "arguments": {"countryCode": "US"}})
    reply = receive()
    error = reply.get("error", {})
    if (reply.get("id") != TRENDS_REQUEST_ID or "result" in reply or error.get("code") != -32602
            or error.get("data") != f"Tool not found: {name}"):
        raise AssertionError("Expected disabled Trending Topics to return a tool-not-found error")


def prepare_trends(home):
    directory = home / ".threads-mcp/apps/default"
    directory.mkdir(mode=0o700, parents=True)
    file = directory / "app.token"
    file.write_text("synthetic-app-token")
    file.chmod(0o600)


def check_enabled_trends(tools, send, receive):
    schema = next(tool["inputSchema"] for tool in tools if tool["name"] == TRENDS)
    countries = schema["properties"]["countryCode"]["enum"]
    if schema["required"] != ["countryCode"] or set(countries) != {"BR", "JP", "TW", "US", "VN"}:
        raise AssertionError("Unexpected country schema")
    # Never submit a valid country to a running adapter.
    send(id=TRENDS_REQUEST_ID, method="tools/call", params={"name": TRENDS, "arguments": {}})
    reply = receive()
    result = reply.get("result", {})
    if (reply.get("id") != TRENDS_REQUEST_ID or result.get("isError") is not True
            or "INVALID_ARGUMENT" not in json.dumps(result.get("content"))):
        raise AssertionError("Expected local rejection of missing country")


def run_smoke(jar: Path, ping=False, writes=False, *, expected_version=None, trends_home=None) -> set:
    if not jar.is_file():
        raise FileNotFoundError(f"Build the JAR first: {jar}")
    with ZipFile(jar) as archive:
        manifest = BytesHeaderParser().parsebytes(archive.read("META-INF/MANIFEST.MF"))
    version = manifest.get("Implementation-Version")
    if not version:
        raise AssertionError("Missing JAR implementation version")
    if expected_version is not None and version != expected_version:
        raise ValueError(f"Expected JAR version {expected_version}")
    messages = queue.Queue()
    child = subprocess.Popen(
        ["java"] + ([f"-Duser.home={trends_home}"] if trends_home else []) + ["-jar", str(jar.resolve()), "--spring.config.location=classpath:/application.yml"] + (["--threads.bootstrap.smoke-enabled=true"] if ping else []),
        env={"PATH": os.environ["PATH"], **({"THREADS_TRENDING_ENABLED": "true"} if trends_home else {}), "THREADS_ACCESS_TOKEN": "",
             "THREADS_WRITE_ENABLED": "true" if writes else "false"},
        stdin=subprocess.PIPE, stdout=subprocess.PIPE,
        stderr=None, text=True, encoding="utf-8", bufsize=1,
    )

    def read_stdout():
        try:
            for line in child.stdout:
                messages.put(line)
        except (OSError, UnicodeError) as error:
            messages.put(error)
        finally:
            messages.put(EOF_MARKER)

    reader = threading.Thread(target=read_stdout, daemon=True)
    reader.start()

    def send(obj):
        child.stdin.write(json.dumps(obj, ensure_ascii=False) + "\n")
        child.stdin.flush()

    def await_response(request_id, timeout=40):
        deadline = time.monotonic() + timeout
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError(f"Response {request_id} timed out")
            try:
                line = messages.get(timeout=remaining)
            except queue.Empty as exc:
                raise TimeoutError(f"Response {request_id} timed out") from exc
            if isinstance(line, Exception):
                raise RuntimeError("Cannot read STDOUT") from line
            if line is EOF_MARKER:
                raise RuntimeError(f"MCP process ended (exit={child.poll()})")
            try:
                message = json.loads(line)
            except json.JSONDecodeError as exc:
                raise RuntimeError("Unexpected non-JSON output on STDOUT") from exc
            if not isinstance(message, dict) or message.get("jsonrpc") != "2.0":
                raise RuntimeError("Expected a JSON-RPC object")
            if message.get("id") != request_id:
                continue  # Notifications, not the response.
            return message

    def call(request_id, method, params=None):
        obj = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            obj["params"] = params
        send(obj)
        message = await_response(request_id)
        if "error" in message:
            raise RuntimeError(f"JSON-RPC error for request {request_id}: {message['error']}")
        return message["result"]

    try:
        # Legacy STDIO protocol version; the server may negotiate a supported revision.
        initialize = call(1, "initialize", {
            "protocolVersion": "2025-11-25",
            "capabilities": {},
            "clientInfo": {"name": "threads-read-smoke", "version": "0.1"},
        })
        if not initialize.get("protocolVersion"):
            raise AssertionError("Missing negotiated protocol version")
        if initialize.get("serverInfo", {}).get("version") != version:
            raise AssertionError("MCP server version differs from JAR implementation version")
        print("Initialize:", initialize["protocolVersion"], "server:", version)
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        listing = call(2, "tools/list", {})
        extras = {"threads_create_thread", "threads_reply_to_thread"} if writes else set()
        if ping:
            extras.add("threads_bootstrap_ping")
        if trends_home:
            extras.add(TRENDS)
        # A local build may still carry the previous release version until the release PR.
        legacy = (expected_version is not None
                  and version.startswith(tuple(f"0.{minor}." for minor in range(14)))
                  and not any(tool.get("name") == OUTGOING for tool in listing.get("tools", [])))
        tools = check_catalog(listing, extras, legacy=legacy)
        print("tools/list:", sorted(tool["name"] for tool in tools))
        if trends_home:
            check_enabled_trends(tools, lambda **fields: send(dict(jsonrpc="2.0", **fields)),
                                 lambda: await_response(TRENDS_REQUEST_ID))
        elif expected_version is None:
            check_disabled_trends(lambda **fields: send(dict(jsonrpc="2.0", **fields)),
                                  lambda: await_response(TRENDS_REQUEST_ID))
        if ping:
            result = call(3, "tools/call", {"name": "threads_bootstrap_ping", "arguments": {}})
            if result.get("isError") or "pong" not in json.dumps(result):
                raise AssertionError("Diagnostic failed")
        else:
            result = call(3, "tools/call", {"name": "threads_get_profile", "arguments": {}})
            if not result.get("isError") or result["structuredContent"]["code"] != "NOT_AUTHORIZED":
                raise AssertionError("Expected missing-token error")
        if expected_version is None and not ping:
            outgoing = call(172, "tools/call", {"name": OUTGOING, "arguments": {"limit": 1}})
            if not outgoing.get("isError") or outgoing["structuredContent"]["code"] != "NOT_AUTHORIZED":
                raise AssertionError("Outgoing replies must require a user token")
        if writes:
            invalid = call(4, "tools/call", {"name": "threads_create_thread",
                                             "arguments": {"text": "fixture", "threadId": "123"}})
            if invalid.get("isError") is not True or not any(
                    part.get("type") == "text" and "INVALID_ARGUMENT" in part.get("text", "")
                    for part in invalid.get("content", [])):
                raise AssertionError("Expected SDK input validation error")
        child.stdin.close()
        try:
            status = child.wait(timeout=EXIT_TIMEOUT)
        except subprocess.TimeoutExpired as exc:
            raise TimeoutError("MCP process did not exit after stdin EOF") from exc
        if status != 0:
            raise RuntimeError(f"MCP process exited with status {status}")
        reader.join(timeout=EXIT_TIMEOUT)
        if reader.is_alive() or messages.get_nowait() is not EOF_MARKER:
            raise RuntimeError("Unexpected trailing output or missing EOF on STDOUT")
    finally:
        if child.poll() is None:
            child.terminate()
            try:
                child.wait(timeout=EXIT_TIMEOUT)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()
        if not child.stdin.closed:
            try:
                child.stdin.close()
            except BrokenPipeError:
                pass
        reader.join(timeout=EXIT_TIMEOUT)
        if not reader.is_alive():
            child.stdout.close()
    print("PASS: MCP initialize, tools/list, tools/call, clean exit; no Meta request.")
    return {tool["name"] for tool in tools}


def save_catalog(path, names):
    if path:
        path.write_text("".join(name + "\n" for name in sorted(names)), encoding="utf-8")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path, nargs="?", default=Path("target/threads-mcp-spring-ai.jar"))
    parser.add_argument("--catalog-out", type=Path, help="Save public tool names for release checks")
    parser.add_argument("--read-only-version", help="Check only the read-only server at this JAR version")
    args = parser.parse_args(argv)
    if args.read_only_version is not None:
        if args.catalog_out:
            parser.error("--catalog-out requires the complete public catalog")
        run_smoke(args.jar, expected_version=args.read_only_version)
        return
    public = run_smoke(args.jar)
    run_smoke(args.jar, ping=True)  # The opt-in diagnostic catalog is not public.
    public.update(run_smoke(args.jar, writes=True))
    if sys.platform in ("darwin", "linux"):
        with tempfile.TemporaryDirectory() as work:
            home = Path(work).resolve()
            prepare_trends(home)
            public.update(run_smoke(args.jar, trends_home=home))
    save_catalog(args.catalog_out, public)


if __name__ == "__main__":
    main()
