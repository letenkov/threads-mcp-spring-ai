"""Build the isolated Desktop ZIP from the file probe JAR."""
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parents[2] / "scripts"))
from package_plugins import manifest, validate, write_archive

NAME = "threads-file-test4"
VERSION = "0.1.0"
JAR = NAME + ".jar"
ZIP = ROOT / "target" / f"{NAME}-{VERSION}.zip"


def package():
    for label in ("A", "B"):
        png = ZIP.parent / f"threads-test4-{label}.png"
        if not png.exists():
            subprocess.run(["java", "-Djava.awt.headless=true", str(ROOT / "Fixture.java"),
                            str(png), label], check=True)
    jar = ZIP.parent / JAR
    with ZipFile(jar) as source:
        classes = {name for name in source.namelist()
                   if name.startswith("BOOT-INF/classes/") and not name.endswith("/")}
        expected = {"BOOT-INF/classes/" + n for n in [
            "application.yml", "logback-spring.xml", "ru/letenkov/probe/ConsentProbe.class",
            "ru/letenkov/probe/PngReader.class", "ru/letenkov/probe/ConsentProbe$1.class",
            "ru/letenkov/probe/ConsentProbe$2.class", "ru/letenkov/probe/Folders.class"]}
        if classes != expected or source.testzip():
            raise ValueError("Unexpected probe resources")
    server = dict(type="stdio", command="java", cwd="${PLUGIN_ROOT}",
                  args=["-jar", "${PLUGIN_ROOT}/server/" + JAR,
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.main.web-application-type=none",
                        "--spring.ai.mcp.server.stdio=true"])
    files = {
        "plugin.json": manifest("plugin", name=NAME, version=VERSION,
                                description="Confirm before reading one PNG from your approved folders. No download, account or publication. Java 21."),
        "mcp.json": manifest("mcp", mcpServers={NAME: server}),
        "server/" + JAR: jar.read_bytes(),
    }
    write_archive(ZIP, files)
    ZIP.with_suffix(".zip.sha256").write_bytes(validate(ZIP, files))
    print(ZIP)


if __name__ == "__main__":
    package()
