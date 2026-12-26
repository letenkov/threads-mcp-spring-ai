"""Build the private first-run STDIO package from a verified Java 21 JAR."""
import argparse
import json
import re
import stat
import unicodedata
import xml.etree.ElementTree as ET
import zlib
from email.parser import BytesHeaderParser
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile, ZipInfo, ZIP_DEFLATED

from release_version import PROJECT_VERSION, matches_release

JAR = "threads-mcp-spring-ai.jar"
SCHEMA = "https://agent-plugins.org/schemas/1.0.0/"
POM = Path(__file__).resolve().parents[1] / "pom.xml"
PUBLISH_SKILL = POM.parent / "plugin/skills/publish-to-threads/SKILL.md"
MAX_SIZE = 100_000_000
PRIVATE = re.compile(
    rb"asdk_app_[a-f0-9]{32}|tunnel_[a-f0-9]{32}|-----BEGIN [A-Z ]*PRIVATE KEY-----|"
    rb"(?:threads[._-])?(?:access[-_]token|app[-_]secret|user[-_]id|token)"
    rb"""["']?[ \t]*[:=][ \t]*["']?[a-z0-9_-]{2,}""", re.I)


def manifest(kind, **fields):
    data = {"$schema": SCHEMA + kind + ".schema.json", **fields}
    return (json.dumps(data, indent=2) + "\n").encode()


def project_version(tag=None):
    version = ET.parse(POM).findtext("{*}version")
    if not re.fullmatch(PROJECT_VERSION, version or ""):
        raise ValueError("pom.xml: invalid project version")
    if tag is not None and not matches_release(version, tag):
        raise ValueError("pom.xml: stable release tag mismatch")
    return version


def plugin_metadata():
    project = ET.parse(POM)

    def required(path):
        value = project.findtext("/".join("{*}" + part for part in path.split("/")))
        if not value or not value.strip():
            raise ValueError(f"pom.xml: missing {path}")
        return value.strip()

    return {
        "author": {"name": required("developers/developer/name"),
                   "url": required("developers/developer/url")},
        "homepage": required("url"),
        "repository": required("scm/url"),
        "license": required("licenses/license/name"),
    }


def bounded_read(path, limit=MAX_SIZE):
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError("package: file size limit exceeded")
    return data


def entries(archive, label):
    seen = set()
    total = 0
    if len(archive.filelist) > 5000:
        raise ValueError(f"{label}: entry count limit exceeded")
    for index, info in enumerate(archive.infolist()):
        where = f"{label} entry {index}"
        name = info.orig_filename
        parts = name.removesuffix("/").split("/")
        key = unicodedata.normalize("NFC", "/".join(parts)).casefold()
        if (len(parts) > 20 or any(p in ("", ".", "..") for p in parts)
                or not name.isprintable() or "\\" in name or ":" in name or key in seen):
            raise ValueError(f"{where}: unsafe or duplicate path")
        seen.add(key)
        mode = stat.S_IFMT(info.external_attr >> 16)
        if mode not in (0, stat.S_IFDIR if info.is_dir() else stat.S_IFREG) or info.flag_bits & 1:
            raise ValueError(f"{where}: invalid type or encryption")
        total += info.file_size
        if info.file_size > 100 * 2**20 or total > 512 * 2**20:
            raise ValueError(f"{where}: expanded size limit exceeded")
        yield info


def checked_jar(jar, version):
    binary = bounded_read(jar)
    with ZipFile(BytesIO(binary)) as source:
        if source.comment:
            raise ValueError(f"{JAR}: unexpected comment")
        for index, item in enumerate(entries(source, JAR)):
            path = item.filename.lower()
            data = source.read(item)
            if (item.comment or ".env" in path or Path(path).name in {"config.properties", "token.json", ".app.json"}
                    or path.endswith(("/desktopfixture.class", "/managedfixture.class", "/previewconfiguration.class"))
                    or "fixtures/" in path or path.endswith((".key", ".pem", ".p12", ".jks"))
                    or (path.startswith("boot-inf/classes/") and not item.is_dir()
                        and not path.endswith(".class") and path not in {
                            "boot-inf/classes/application.yml", "boot-inf/classes/logback-spring.xml"})
                    or (not path.endswith(".jar") and PRIVATE.search(data))):
                raise ValueError(f"{JAR} entry {index}: private or unexpected resource")
        if "BOOT-INF/classes/ru/letenkov/threadsmcp/token/DesktopImport.class" not in source.namelist():
            raise ValueError(f"{JAR}: missing desktop import")
        if "BOOT-INF/classes/ru/letenkov/threadsmcp/service/DesktopPublishingConfiguration.class" not in source.namelist():
            raise ValueError(f"{JAR}: missing desktop publishing configuration")
        versions = BytesHeaderParser().parsebytes(
            source.read("META-INF/MANIFEST.MF")).get_all("Implementation-Version")
        if versions != [version]:
            raise ValueError(f"{JAR}: version mismatch with pom.xml")
    return binary


def payload(binary, version):
    name = "threads-mcp"
    args = ["-jar", "${PLUGIN_ROOT}/server/" + JAR,
            "--spring.config.location=classpath:/application.yml",
            "--spring.profiles.active=default", "--spring.main.web-application-type=none",
            "--spring.ai.mcp.server.stdio=true", "--threads.write-enabled=false",
            "--threads.bootstrap.smoke-enabled=false", "--threads.api.access-token=",
            "--threads.desktop-publishing=true", "--spring.ai.mcp.server.request-timeout=90s",
            "--threads.desktop-import=true", "--threads.token.management-enabled=true",
            "--threads.token.shared-enabled=true", "--threads.token.auto-refresh-enabled=true",
            "--threads.token.storage-type=file",
            "--threads.token.storage-path=${user.home}/.threads-mcp/token.json",
            "--threads.token.refresh-threshold-days=7", "--threads.token.refresh-check-interval=PT6H"]
    server = dict(type="stdio", command="java", args=args, cwd="${PLUGIN_ROOT}")
    skill = f"""---
name: check-threads-mcp
description: Check one approved Threads profile read with {name}.
---

Only when the user explicitly approves a profile read, use {name} alone.
If unavailable or ambiguous, stop. Call threads_get_profile once with {{}}.
Report success or the observed error code only. Never display profile data,
ask for credentials, run commands, read files, retry or switch connections.
"""
    return {
        "plugin.json": manifest("plugin", name=name, version=version,
                                **plugin_metadata(),
                                description="Threads MCP for macOS and Linux. Read by default. Confirm posts and replies. Java 21 and private config.properties."),
        "mcp.json": manifest("mcp", mcpServers={name: server}),
        "skills/check-threads-mcp/SKILL.md": skill.encode(),
        "skills/publish-to-threads/SKILL.md": PUBLISH_SKILL.read_bytes(),
        "server/" + JAR: binary,
    }


def write_archive(path, files):
    with ZipFile(path, "w") as archive:
        for filename, data in sorted(files.items()):
            entry = ZipInfo(filename)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, data, compress_type=ZIP_DEFLATED)

def validate(path, files):
    binary = bounded_read(path)
    with ZipFile(BytesIO(binary)) as archive:
        if archive.comment:
            raise ValueError("ZIP: unexpected comment")
        remaining = set(files)
        for index, item in enumerate(entries(archive, "ZIP")):
            name = item.filename
            if name not in remaining:
                raise ValueError(f"ZIP entry {index}: unexpected resource")
            remaining.remove(name)
            if item.comment or item.extra or item.external_attr != 0o100644 << 16:
                raise ValueError(f"{name}: unexpected metadata")
            if archive.read(item) != files[name]:
                raise ValueError(f"{name}: differs from verified build or template")
        if remaining:
            raise ValueError(f"{min(remaining)}: missing resource")
    return f"{sha256(binary).hexdigest()}  {path.name}\n".encode("ascii")


def package(jar, output, tag=None, verify=None):
    version = project_version(tag)
    files = payload(checked_jar(jar, version), version)
    filename = f"threads-mcp-{version}.zip"
    if verify is not None:
        if verify.name != filename:
            raise ValueError("ZIP: filename mismatch with pom.xml")
        checksum = validate(verify, files)
        if bounded_read(verify.with_suffix(".zip.sha256"), 256) != checksum:
            raise ValueError("ZIP: SHA-256 or checksum filename mismatch")
        return verify
    output.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output) as temp:
        path = Path(temp) / filename
        write_archive(path, files)
        checksum = validate(path, files)
        sidecar = path.with_suffix(".zip.sha256")
        sidecar.write_bytes(checksum)
        path.replace(output / filename)
        sidecar.replace(output / sidecar.name)
    return output / filename


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path, nargs="?", default=Path("target") / JAR)
    parser.add_argument("--tag", help="Require a matching stable release tag")
    parser.add_argument("--verify", type=Path, help="Check an existing ZIP and checksum")
    args = parser.parse_args()
    try:
        print(package(args.jar, Path("target/desktop-import"), args.tag, args.verify))
    except (BadZipFile, KeyError, OSError, RuntimeError, EOFError, ET.ParseError, zlib.error, UnicodeError):
        parser.exit(1, "JAR/ZIP, checksum or pom.xml: unreadable or damaged file\n")
    except ValueError as error:
        parser.exit(1, f"{error}\n")
