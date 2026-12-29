"""Build and exercise an isolated, credential-free STDIO example after Maven verify."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
from threading import Timer
from zipfile import ZipFile, ZipInfo

TARGET = Path(__file__).resolve().parents[1] / "target"
OUT = TARGET / "trending-preview"
JAR = OUT / "threads-trending-preview.jar"
PACKAGE = "ru/letenkov/threadsmcp/client/"
TOOL = "threads_get_trending_topics"
LIBS = ("mcp-core", "mcp-json-jackson3", "jackson-annotations", "jackson-core", "jackson-databind",
        "reactor-core", "reactive-streams", "slf4j-api", "json-schema-validator", "itu",
        "jackson-dataformat-yaml", "snakeyaml-engine")


def build():
    """Allowlist the Boot launcher, MCP runtime, parser and test entry point only."""
    OUT.mkdir(exist_ok=True)
    with ZipFile(TARGET / "threads-mcp-spring-ai.jar") as source, ZipFile(JAR, "w") as out:
        assert "BOOT-INF/classes/" + PACKAGE + "TrendingPreview.class" not in source.namelist()
        def add(name, data):
            out.writestr(ZipInfo(name), data)

        add("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\r\n"
            b"Main-Class: org.springframework.boot.loader.launch.JarLauncher\r\n"
            b"Start-Class: ru.letenkov.threadsmcp.client.TrendingPreview\r\n"
            b"Implementation-Version: 0.13.0-preview.1\r\n\r\n")
        for name in sorted(source.namelist()):
            if name.startswith("org/springframework/boot/loader/") or name in (
                    "BOOT-INF/classes/", "META-INF/LICENSE.txt", "META-INF/NOTICE.txt"):
                add(name, source.read(name))
        for lib in LIBS:
            entry, = [name for name in source.namelist() if name.startswith("BOOT-INF/lib/" + lib + "-")]
            add(entry, source.read(entry))
        for name in ("ApiErrorMapper", "RetryAfter", "TrendingTopicsPayload", "TrendingPreview"):
            root = "test-classes" if name == "TrendingPreview" else "classes"
            folder = TARGET / root / PACKAGE
            files = [folder / (name + ".class"), *sorted(folder.glob(name + "$*.class"))]
            for file in files:
                add("BOOT-INF/classes/" + PACKAGE + file.name, file.read_bytes())
        add("META-INF/LICENSE-project", (TARGET.parent / "LICENSE").read_bytes())


def smoke(jar, *, validate_schema=False):
    """Use real MCP frames over STDIO with a bounded lifetime and no inherited credentials."""
    marker = "discard-this-test-value"
    env = {"PATH": os.environ["PATH"], "THREADS_ACCESS_TOKEN": marker, "THREADS_WRITE_ENABLED": "true"}
    with subprocess.Popen(["java", "-jar", str(jar)], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, text=True, encoding="utf-8") as child:
        timer = Timer(30, child.kill)
        timer.start()
        sequence = 0

        def rpc(method, params, notify=False):
            nonlocal sequence
            sequence += 1
            request = {"jsonrpc": "2.0", "method": method, "params": params}
            if not notify:
                request["id"] = sequence
            print(json.dumps(request), file=child.stdin, flush=True)
            if not notify:
                line = child.stdout.readline()
                assert marker not in line
                response = json.loads(line)
                assert response["id"] == sequence
                return response

        def call(arguments):
            result = rpc("tools/call", {"name": TOOL, "arguments": arguments})["result"]
            data = result["structuredContent"]
            assert data == json.loads(result["content"][0]["text"])
            return result["isError"], data

        try:
            init = rpc("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                      "clientInfo": {"name": "preview-test", "version": "1"}})
            assert init["result"]["serverInfo"]["name"] == "threads-trending-offline-preview"
            rpc("notifications/initialized", {}, notify=True)
            tool, = rpc("tools/list", {})["result"]["tools"]
            assert tool["name"] == TOOL
            hints = tool["annotations"]
            assert hints["readOnlyHint"] and hints["idempotentHint"]
            assert not hints["destructiveHint"] and not hints["openWorldHint"]
            schema = tool["inputSchema"]
            if validate_schema:
                from jsonschema import Draft202012Validator
                Draft202012Validator.check_schema(schema)
                Draft202012Validator.check_schema(tool["outputSchema"])
                inputs = Draft202012Validator(schema)
                outputs = Draft202012Validator(tool["outputSchema"])
            assert schema["required"] == ["countryCode"] and not schema["additionalProperties"]
            countries = ["BR", "JP", "TW", "US", "VN"]
            assert schema["properties"]["countryCode"]["enum"] == countries
            assert tool["outputSchema"]["properties"]["synthetic"]["const"] is True
            for country in countries:
                error, data = call({"countryCode": country})
                if validate_schema:
                    inputs.validate({"countryCode": country})
                    outputs.validate(data)
                assert not error and data["synthetic"] is True and data["countryCode"] == country
                assert set(data) == {"countryCode", "synthetic", "trends"}
                topics = data["trends"]
                assert len(topics) == {"VN": 0, "US": 2}.get(country, 1)
                for topic in topics:
                    assert topic["trendId"].isdigit() and topic["title"]
                    assert set(topic) == ({"title", "trendId"} if country == "JP"
                                          else {"title", "trendId", "description"})
                if country == "US":
                    assert [item["trendId"] for item in topics] == ["0007", "9007199254740993"]
                    assert call({"countryCode": country}) == (False, data)
            for args in [{}, {"countryCode": "US", "access_token": marker},
                         *({"countryCode": v} for v in ("us", "CA", "US ", None, 1, [], marker))]:
                error, data = call(args)
                if validate_schema:
                    assert not inputs.is_valid(args)
                assert error and data["code"] == "INVALID_ARGUMENT" and data["retryable"] is False
            for name in ("threads_get_profile", "threads_search_posts", "threads_publish_post"):
                response = rpc("tools/call", {"name": name, "arguments": {}})
                assert response["error"]["code"] == -32602
            child.stdin.close()
            assert child.wait(timeout=5) == 0
            assert not child.stdout.read() and marker not in child.stderr.read()
        finally:
            timer.cancel()
            if child.poll() is None:
                child.kill()
    print("PASS offline MCP preview: 5 countries, repeat, 9 invalid inputs, 3 unavailable tools, clean exit")


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without Python optimization to enforce smoke assertions")
    build()
    smoke(JAR, validate_schema=os.environ.get("CHECK_PREVIEW_SCHEMA") == "1")
    digest = hashlib.sha256(JAR.read_bytes()).hexdigest()
    JAR.with_suffix(".jar.sha256").write_text(f"{digest}  {JAR.name}\n", encoding="ascii")
    shutil.copyfile(TARGET.parent / "docs/development/trending-preview.md", OUT / "README.md")
    print("SHA-256", digest)
