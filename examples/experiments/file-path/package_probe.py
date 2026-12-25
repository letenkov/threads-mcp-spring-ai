"""Build the isolated Desktop ZIP from the file probe JAR."""
from pathlib import Path
from hashlib import sha256
import subprocess
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parents[2] / "scripts"))
from package_plugins import manifest, validate, write_archive

NAME = "threads-file-test2"
VERSION = "0.1.0"
JAR = NAME + ".jar"
ZIP = ROOT / "target" / f"{NAME}-{VERSION}.zip"


PNG = ZIP.parent / "threads-file-test2.png"


def package():
    if not PNG.exists():
        subprocess.run(["java", "-Djava.awt.headless=true", str(ROOT / "Fixture.java"), str(PNG)], check=True)
    if PNG.is_symlink() or not PNG.is_file() or PNG.stat().st_size > 65536:
        raise ValueError("Invalid fixture")
    data = PNG.read_bytes()
    if not data.startswith(bytes.fromhex("89504e470d0a1a0a")):
        raise ValueError("Expected PNG")
    path_hash = sha256(str(PNG).encode()).hexdigest()
    png_hash = sha256(data).hexdigest()
    jar = ZIP.parent / JAR
    with ZipFile(jar) as source:
        classes = {name for name in source.namelist()
                   if name.startswith("BOOT-INF/classes/") and not name.endswith("/")}
        expected = {"BOOT-INF/classes/" + n for n in [
            "application.yml", "logback-spring.xml", "ru/letenkov/probe/PathProbe.class",
            "ru/letenkov/probe/PathProbe$1.class"]}
        if classes != expected or source.testzip():
            raise ValueError("Unexpected probe resources")
    server = dict(type="stdio", command="java", cwd="${PLUGIN_ROOT}",
                  args=["-Dprobe.pathHash=" + path_hash, "-Dprobe.pngHash=" + png_hash,
                        "-jar", "${PLUGIN_ROOT}/server/" + JAR,
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.main.web-application-type=none",
                        "--spring.ai.mcp.server.stdio=true"])
    files = {
        "plugin.json": manifest("plugin", name=NAME, version=VERSION,
                                description="Check one fixed local test PNG. No download, account or publication. Java 21."),
        "mcp.json": manifest("mcp", mcpServers={NAME: server}),
        "server/" + JAR: jar.read_bytes(),
    }
    write_archive(ZIP, files)
    ZIP.with_suffix(".zip.sha256").write_bytes(validate(ZIP, files))
    print(ZIP)


if __name__ == "__main__":
    package()
