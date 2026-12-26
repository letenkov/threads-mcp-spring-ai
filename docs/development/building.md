# Build from source

[Documentation](../README.md) · [Install the release JAR](../en/installation.md)

The current source builds `0.7.0-SNAPSHOT`. The latest stable download is
[v0.6.2](../releases/v0.6.2.md). Maven supplies the JAR manifest, MCP server
version and plugin package version. Run `python3 -B scripts/check_release_docs.py`
without a release tag during development. A snapshot cannot pass the tagged release check.

## Build and smoke test

Install a JDK 21 distribution such as [Temurin 21](https://adoptium.net/temurin/releases/?version=21)
for your OS and CPU. Set `JAVA_HOME` to the JDK directory, put its `bin` on
`PATH` and install Python 3. Run these commands from the repository root.
No separate Maven installation is needed. The included Maven Wrapper downloads Maven 3.9.9
and checks its SHA-256 digest. On Windows use `.\mvnw.cmd` and `py -3`.
Dependency resolution requires Maven Central or a populated local cache.
The project uses Spring Boot 4.2.1 and Spring AI 2.1.1.

```bash
java -version
javac -version
python3 --version
./mvnw -version
./mvnw -B --no-transfer-progress clean verify
python3 -m unittest discover -s scripts -p 'test_*.py'
python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
```

The Python 3 smoke test starts a clean process without credentials, verifies the
exact catalog and a missing-token error, then checks the diagnostic and write catalogs separately.
Maven also exercises eight read tools and two text write tools over STDIO with simulated API responses.
Logs go to stderr. Only MCP JSON-RPC belongs on stdout.

## Verify reproducible packaging

After the first successful build, run these commands from the same directory
on macOS or Linux with `shasum` installed. Use the same JDK, Maven and dependencies for both builds.

```bash
(
  set -e
  first=$(shasum -a 256 target/threads-mcp-spring-ai.jar)
  ./mvnw -B --no-transfer-progress clean verify
  printf '%s\n' "$first" | shasum -a 256 -c -
)
```

The POM fixes archive timestamps. Use the Git commit to identify the source
revision. See [v0.6.2 verification results](v0.6.2-review.md) for the tested environment.
