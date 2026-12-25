"""Package the isolated probe without adding it to the release workflow."""
from pathlib import Path
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parents[2] / "scripts"))
from package_plugins import manifest, validate, write_archive

NAME = "threads-confirm-test"
JAR = NAME + ".jar"
TARGET = ROOT / "target"
ZIP = TARGET / (NAME + "-0.1.0.zip")


def package():
    jar = TARGET / JAR
    with ZipFile(jar) as source:
        classes = {name for name in source.namelist()
                   if name.startswith("BOOT-INF/classes/") and not name.endswith("/")}
        expected = {"BOOT-INF/classes/" + n for n in [
            "application.yml", "logback-spring.xml", "ru/letenkov/probe/ConfirmationProbe.class",
            "ru/letenkov/probe/ConfirmationProbe$1.class"]}
        if classes - expected or source.testzip():
            raise ValueError("Unexpected probe resources")
    server = dict(type="stdio", command="java", cwd="${PLUGIN_ROOT}",
                  args=["-jar", "${PLUGIN_ROOT}/server/" + JAR,
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.main.web-application-type=none",
                        "--spring.ai.mcp.server.stdio=true"])
    files = {
        "plugin.json": manifest("plugin", name=NAME, version="0.1.0",
                                description="Offline Threads confirmation demo. No account, no posts. Requires Java 21."),
        "mcp.json": manifest("mcp", mcpServers={NAME: server}),
        "server/" + JAR: jar.read_bytes(),
    }
    write_archive(ZIP, files)
    ZIP.with_suffix(".zip.sha256").write_bytes(validate(ZIP, files))
    print(ZIP)


if __name__ == "__main__":
    package()
