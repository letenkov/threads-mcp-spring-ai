#!/usr/bin/env python3
"""Dependency-free local JSON-RPC smoke test. Never calls Meta."""
from pathlib import Path
import json
import os
import queue
import subprocess
import sys
import threading
import time

EOF_MARKER = object()

def run_smoke(jar: Path, ping=False, writes=False) -> None:
    if not jar.is_file():
        raise FileNotFoundError(f"Build the JAR first: {jar}")
    messages = queue.Queue()
    child = subprocess.Popen(
        ["java", "-jar", str(jar.resolve()), "--spring.config.location=classpath:/application.yml"] + (["--threads.bootstrap.smoke-enabled=true"] if ping else []),
        env={"PATH": os.environ["PATH"], "THREADS_ACCESS_TOKEN": "",
             "THREADS_WRITE_ENABLED": "true" if writes else "false"},
        stdin=subprocess.PIPE, stdout=subprocess.PIPE,
        stderr=None, text=True, encoding="utf-8", bufsize=1,
    )

    def read_stdout():
        try:
            for line in child.stdout:
                messages.put(line)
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
            if "error" in message:
                raise RuntimeError(f"JSON-RPC error for request {request_id}: {message['error']}")
            return message["result"]

    def call(request_id, method, params=None):
        obj = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            obj["params"] = params
        send(obj)
        return await_response(request_id)

    try:
        # Legacy STDIO protocol version; the server may negotiate a supported revision.
        initialize = call(1, "initialize", {
            "protocolVersion": "2025-11-25",
            "capabilities": {},
            "clientInfo": {"name": "threads-read-smoke", "version": "0.1"},
        })
        if not initialize.get("protocolVersion"):
            raise AssertionError("Missing negotiated protocol version")
        print("Initialize:", initialize["protocolVersion"])
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        listing = call(2, "tools/list", {})
        names = {tool["name"] for tool in listing.get("tools", [])}
        expected = {"threads_get_" + suffix for suffix in ("profile", "threads", "thread", "insights", "replies", "conversation")}
        write_names = {"threads_create_thread", "threads_reply_to_thread"}
        if writes:
            expected.update(write_names)
        if ping:
            expected.add("threads_bootstrap_ping")
        if names != expected or len(names) != len(listing["tools"]) or listing.get("nextCursor"):
            raise AssertionError(f"Unexpected catalog: {names}")
        for tool in listing["tools"]:
            read_only = tool["name"] not in write_names
            annotations = tool["annotations"]
            if annotations["readOnlyHint"] != read_only or annotations["idempotentHint"] != read_only:
                raise AssertionError("Unexpected write hints")
            if "token" in json.dumps(tool["inputSchema"]).lower():
                raise AssertionError("Unexpected credential parameter")
        print("tools/list:", sorted(names))
        if ping:
            result = call(3, "tools/call", {"name": "threads_bootstrap_ping", "arguments": {}})
            if result.get("isError") or "pong" not in json.dumps(result):
                raise AssertionError("Diagnostic failed")
        else:
            result = call(3, "tools/call", {"name": "threads_get_profile", "arguments": {}})
            if not result.get("isError") or result["structuredContent"]["code"] != "NOT_AUTHORIZED":
                raise AssertionError("Expected missing-token error")
        print("PASS: MCP initialize, tools/list, tools/call; no Meta request.")
    finally:
        if child.stdin:
            try: child.stdin.close()
            except BrokenPipeError: pass
        try:
            child.wait(timeout=5)
        except subprocess.TimeoutExpired:
            child.terminate()
            try: child.wait(timeout=5)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()
        if child.stdout:
            child.stdout.close()

if __name__ == "__main__":
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("target/threads-mcp-spring-ai.jar")
    run_smoke(path)
    run_smoke(path, ping=True)
    run_smoke(path, writes=True)
