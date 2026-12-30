# Build from source

[Documentation](../README.md) · [Install the release JAR](../en/installation.md)

The current source builds `0.14.0`. The latest stable download is
[v0.14.0](../releases/v0.14.0.md). Maven supplies the JAR manifest, MCP server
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
Maven also exercises nine default read tools and two text write tools over STDIO with simulated API responses.
Logs go to stderr. Only MCP JSON-RPC belongs on stdout.

## Verify reproducible packaging

The POM sets the archive timestamp. During Spring Boot repackaging, the Maven
JVM's time zone also affected the NTFS modification times stored in ZIP extra
fields. A three-hour shift changed the JAR checksum even when every entry had
identical content. The plugin ZIP embeds that JAR, so its checksum changed too.

[.mvn/jvm.config](../../.mvn/jvm.config) sets `-Duser.timezone=UTC` for Maven.
Use the wrapper and keep this file with the source. Do not override that JVM
property. Launching the packaged server with `java -jar` does not read this file.

To compare two clean builds of the current commit on macOS or Linux, run the
following Bash commands from the repository root. Use the same JDK, Maven,
dependencies, Python and zlib for both builds. Run the tests above separately.
The output stays in a temporary directory, leaving your existing `target` intact.

```bash
(
  set -euo pipefail
  work=$(mktemp -d)
  echo "$work"
  commit=$(git rev-parse HEAD)
  for zone in UTC Europe/Moscow; do
    dir="$work/${zone##*/}"
    mkdir "$dir"
    git archive "$commit" | tar -xf - -C "$dir"
    (
      cd "$dir"
      export TZ="$zone"
      ./mvnw -B --no-transfer-progress clean package -DskipTests
      python3 scripts/package_plugins.py
      python3 scripts/package_plugins.py --verify target/desktop-import/*.zip
      mkdir assets
      cp target/threads-mcp-spring-ai.jar target/desktop-import/*.zip{,.sha256} assets/
      cd assets
      shasum -a 256 threads-mcp-spring-ai.jar > threads-mcp-spring-ai.jar.sha256
      shasum -a 256 -c ./*.sha256
      unzip -p ./*.zip server/threads-mcp-spring-ai.jar | cmp - threads-mcp-spring-ai.jar
    )
  done
  diff -qr "$work/UTC/assets" "$work/Moscow/assets"
)
```

A successful comparison prints no differences. CI uses the same two time zones
and compares all four original files. Matching local builds do not establish
a match with published assets. Compare the exact release tag and build
environment when checking a download.
