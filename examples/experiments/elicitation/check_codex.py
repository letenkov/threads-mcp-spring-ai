"""Install only the locally built demo in a disposable Codex profile and exercise its form."""
import json
import os
from pathlib import Path
from queue import Empty, Queue
import subprocess
import tempfile
from threading import Thread
from zipfile import ZipFile

from package_probe import JAR, NAME, ZIP, package
from test_probe import TOOL

MARKET = "threads-p1-local"


def prepare(root):
    catalog = root / ".agents/plugins"
    catalog.mkdir(parents=True)
    with ZipFile(ZIP) as archive:
        archive.extractall(root / "plugins" / NAME)
    entry = dict(name=NAME, source=dict(source="local", path=f"./plugins/{NAME}"),
                 policy=dict(installation="AVAILABLE", authentication="ON_USE"),
                 category="Developer Tools")
    (catalog / "marketplace.json").write_text(json.dumps(dict(name=MARKET, plugins=[entry])))


def check(proc, case):
    messages = Queue()

    def receive():
        for line in proc.stdout:
            messages.put(line)
        messages.put(None)

    Thread(target=receive, daemon=True).start()

    def send(**fields):
        print(json.dumps(fields), file=proc.stdin, flush=True)

    def call(number, method, decision=None, **params):
        send(id=number, method=method, params=params)
        answered = False
        while True:
            try:
                line = messages.get(timeout=110 if decision == "silent" else 20)
            except Empty:
                raise TimeoutError(method)
            if line is None:
                raise RuntimeError("Unexpected EOF")
            message = json.loads(line)
            if message.get("method") == "mcpServer/elicitation/request":
                form = message["params"]
                if (answered or not decision or form.get("serverName") != NAME
                        or "ТЕСТ ·" not in form["message"] or "ID 73" not in form["message"]):
                    raise RuntimeError("Unexpected form")
                answered = True
                if decision == "silent":
                    continue
                result = dict(action=decision, content={"confirm": True} if decision == "accept" else None)
                send(id=message["id"], result=result)
            elif "method" in message and "id" in message:
                raise RuntimeError("Unexpected client request")
            elif message.get("id") == number:
                if case == "missing" and method == "mcpServer/tool/call":
                    if "error" not in message and not message["result"].get("isError"):
                        raise RuntimeError("Missing server did not reject call")
                    return
                if "error" in message or (decision and not answered):
                    raise RuntimeError(f"Failed {method}")
                return message["result"]

    call(1, "initialize", clientInfo=dict(name="offline", version="1"), capabilities=dict(experimentalApi=True))
    send(method="initialized", params={})
    plugin = f"{NAME}@{MARKET}"
    if case in ("approve", "silent"):
        config = call(10, "config/read")["config"]["plugins"][plugin]
        if config["mcp_servers"][NAME]["default_tools_approval_mode"] != "approve":
            raise RuntimeError("Approval setting missing")
    thread = call(2, "thread/start", ephemeral=True)["thread"]["id"]
    listing = call(3, "mcpServerStatus/list")
    if listing.get("nextCursor"):
        raise RuntimeError("Incomplete catalog")
    sources = [s for s in listing["data"] if TOOL in s["tools"]]
    print(case, [(s["name"], s.get("pluginId")) for s in sources], flush=True)
    params = dict(threadId=thread, server=NAME, tool=TOOL, arguments={"scenario": "comment"})
    identities = [(s["name"], s.get("pluginId")) for s in sources]
    if case == "missing":
        if identities != [("other-probe", None)]:
            raise RuntimeError("Expected only the alternate fixture")
        # A negative lookup by exact name, never dispatch to the available fallback.
        call(4, "mcpServer/tool/call", **params)
        print("Missing server rejected")
        return
    if identities != [(NAME, plugin)]:
        if case == "collision" and identities == [(NAME, None)]:
            print("Manual registration hides the plugin: skip invocation")
            return
        if case == "ambiguous" and len(identities) == 2 and set(identities) == {
                (NAME, plugin), ("other-probe", None)}:
            print("Ambiguous: skip invocation")
            return
        raise RuntimeError("Unexpected server identity")
    if case in ("collision", "ambiguous"):
        raise RuntimeError("Expected a conflicting source")
    decisions = [("decline", "DECLINED"), ("cancel", "CANCELLED"), ("accept", "SIMULATED_ONLY")]
    if case == "silent":
        decisions = [("silent", "NOT_CONFIRMED")]
    for number, (action, expected) in enumerate(decisions, 4):
        result = call(number, "mcpServer/tool/call", action, **params)
        if result.get("isError") or result["content"][0]["text"] != expected:
            raise RuntimeError("Unexpected result")
        print(action, expected, flush=True)


def run(case):
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory).resolve()
        for sub in ("home", "codex"):
            (root / sub).mkdir(mode=0o700)
        prepare(root / "market")
        env = dict(PATH=os.environ["PATH"], HOME=str(root / "home"), CODEX_HOME=str(root / "codex"),
                   TMPDIR=directory)
        commands = [["marketplace", "add", str(root / "market")], ["add", f"{NAME}@{MARKET}"]]
        for args in (commands if case != "missing" else []):
            subprocess.run(["codex", "plugin", *args], env=env, cwd=root, check=True, timeout=30)
        with (root / "codex/config.toml").open("a") as config:
            if case in ("approve", "silent"):
                print(f'[plugins."{NAME}@{MARKET}".mcp_servers."{NAME}"]', file=config)
                print('default_tools_approval_mode = "approve"', file=config)
            if case in ("missing", "ambiguous", "collision"):
                other = NAME if case == "collision" else "other-probe"
                jar = root / "market/plugins" / NAME / "server" / JAR
                print(f'[mcp_servers."{other}"]', file=config)
                print('command = "java"', file=config)
                print('args = ' + json.dumps(["-jar", str(jar)]), file=config)
        with subprocess.Popen(["codex", "app-server"], env=env, cwd=root, stdin=subprocess.PIPE,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True) as proc:
            try:
                check(proc, case)
            finally:
                proc.stdin.close()
                try:
                    proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    raise


if __name__ == "__main__":
    package()
    for case in ("default", "approve", "missing", "ambiguous", "collision", "silent"):
        run(case)
