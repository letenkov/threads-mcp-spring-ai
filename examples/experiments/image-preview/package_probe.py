"""Build the isolated Desktop ZIP from the image preview JAR."""
from pathlib import Path
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parents[2] / "scripts"))
from package_plugins import manifest, validate, write_archive

NAME = "threads-image-i1"
VERSION = "0.1.0"
JAR = NAME + ".jar"
ZIP = ROOT / "target" / f"{NAME}-{VERSION}.zip"


def package():
    jar = ZIP.parent / JAR
    with ZipFile(jar) as source:
        classes = {name for name in source.namelist()
                   if name.startswith("BOOT-INF/classes/") and not name.endswith("/")}
        expected = {"BOOT-INF/classes/" + n for n in [
            "application.yml", "logback-spring.xml", "A/same.png", "B/same.png",
            "ru/letenkov/probe/ImageProbe.class", "ru/letenkov/probe/ImageProbe$1.class",
            "ru/letenkov/probe/ImageProbe$Draft.class"]}
        if classes != expected or source.testzip():
            raise ValueError("Unexpected probe resources")
    server = dict(type="stdio", command="java", cwd="${PLUGIN_ROOT}",
                  args=["-jar", "${PLUGIN_ROOT}/server/" + JAR,
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.main.web-application-type=none",
                        "--spring.ai.mcp.server.stdio=true"])
    skill = "skills/check-image-preview/SKILL.md"
    files = {
        skill: (ROOT / skill).read_bytes(),
        "plugin.json": manifest("plugin", name=NAME, version=VERSION,
                                description="Offline image preview test. Two bundled PNGs only. No account or real publishing. Java 21."),
        "mcp.json": manifest("mcp", mcpServers={NAME: server}),
        "server/" + JAR: jar.read_bytes(),
    }
    write_archive(ZIP, files)
    ZIP.with_suffix(".zip.sha256").write_bytes(validate(ZIP, files))
    print(ZIP)


if __name__ == "__main__":
    package()
