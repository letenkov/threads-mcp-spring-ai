import json
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile, ZipInfo

from package_plugins import JAR, package, project_version, write_archive


class PluginPackages(unittest.TestCase):
    def test_desktop_import(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            jar = root / JAR
            with ZipFile(jar, "w") as archive:
                archive.writestr("META-INF/MANIFEST.MF", f"Implementation-Version: {project_version()}\n")
            with self.assertRaises(ValueError):
                package(jar, root)
            with ZipFile(jar, "a") as archive:
                archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/token/DesktopImport.class", "test")
                archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/service/DesktopPublishingConfiguration.class", "test")
            package(jar, root)
            name = "threads-mcp"
            path = root / (name + f"-{project_version()}.zip")
            checksum = path.with_suffix(".zip.sha256").read_text()
            self.assertEqual(checksum, f"{sha256(path.read_bytes()).hexdigest()}  {path.name}\n")
            with ZipFile(path) as archive:
                self.assertIsNone(archive.testzip())
                self.assertEqual(len(archive.namelist()), 5)
                self.assertEqual(archive.read("server/" + JAR), jar.read_bytes())
                plugin = json.loads(archive.read("plugin.json"))
                self.assertEqual(plugin["name"], name)
                repo = "https://github.com/letenkov/threads-mcp-spring-ai"
                self.assertEqual(plugin["homepage"], repo)
                self.assertEqual(plugin["repository"], repo)
                self.assertEqual(plugin["author"], {"name": "Eugene Letenkov",
                                                    "url": "https://github.com/letenkov"})
                self.assertEqual(plugin["license"], "MIT")
                self.assertIn("config.properties", plugin["description"])
                skill = archive.read("skills/check-threads-mcp/SKILL.md").decode()
                self.assertIn("name: check-threads-mcp\n", skill)
                self.assertIn("use threads-mcp alone", skill)
                publish = archive.read("skills/publish-to-threads/SKILL.md").decode()
                self.assertIn("name: publish-to-threads\n", publish)
                self.assertIn("mcp__threads_mcp__", publish)
                self.assertNotIn("threads-mcp-preview", publish)
                servers = json.loads(archive.read("mcp.json"))["mcpServers"]
                self.assertEqual(list(servers), [name])
                server = servers[name]
                self.assertNotIn("env", server)
                self.assertEqual(server["command"], "java")
                args = server["args"]
                self.assertIn("--threads.write-enabled=false", args)
                self.assertIn("--threads.bootstrap.smoke-enabled=false", args)
                self.assertIn("--threads.api.access-token=", args)
                self.assertIn("--threads.desktop-import=true", args)
                self.assertEqual(args.count("--threads.desktop-publishing=true"), 1)
                self.assertIn("--spring.ai.mcp.server.request-timeout=90s", args)
                self.assertNotIn("config.properties", str(args))
                self.assertIn("token.json", str(args))
                for key in ("management", "shared", "auto-refresh"):
                    self.assertIn(f"--threads.token.{key}-enabled=true", args)
            for filename in (".env", "config.properties", "DesktopFixture.class", "ManagedFixture.class", "PreviewConfiguration.class"):
                with self.subTest(filename=filename):
                    unsafe = root / (filename + ".jar")
                    unsafe.write_bytes(jar.read_bytes())
                    with ZipFile(unsafe, "a") as archive:
                        archive.writestr("BOOT-INF/classes/" + filename, "fixture")
                    with self.assertRaises(ValueError):
                        package(unsafe, root)


class PackageValidation(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.jar = self.root / JAR
        self.build(project_version())
        self.path = package(self.jar, self.root)
        self.sum = self.path.with_suffix(".zip.sha256")

    def build(self, version):
        with ZipFile(self.jar, "w") as archive:
            archive.writestr("META-INF/MANIFEST.MF", f"Implementation-Version: {version}\n")
            archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/token/DesktopImport.class", "test")
            archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/service/DesktopPublishingConfiguration.class", "test")

    def reject(self, *args):
        result = subprocess.run(
            [sys.executable, Path(__file__).with_name("package_plugins.py"), self.jar,
             "--verify", self.path, *args], capture_output=True, cwd=self.root)
        self.assertEqual(result.returncode, 1)
        self.assertTrue(result.stderr)
        self.assertNotIn(b"Traceback", result.stderr)
        self.assertNotIn(b"fixture-secret", result.stderr + result.stdout)

    def test_missing_publishing_configuration(self):
        with ZipFile(self.jar, "w") as archive:
            archive.writestr("META-INF/MANIFEST.MF", f"Implementation-Version: {project_version()}\n")
            archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/token/DesktopImport.class", "test")
        with self.assertRaisesRegex(ValueError, "missing desktop publishing"):
            package(self.jar, self.root)

    def test_packaged_skills_omit_internal_image_milestones(self):
        with ZipFile(self.path) as archive:
            for name in archive.namelist():
                if name.endswith("/SKILL.md"):
                    self.assertNotRegex(archive.read(name).decode(), r"(?i)\bI[1-6]\b")

    def test_missing_publisher_rejects_package(self):
        pom = self.root / "pom.xml"
        pom.write_text(f"<project><version>{project_version()}</version></project>")
        with patch("package_plugins.POM", pom):
            with self.assertRaisesRegex(ValueError, "missing developers/developer/name"):
                package(self.jar, self.root)

    def test_local_versions_and_stable_tags(self):
        pom = self.root / "pom.xml"
        with patch("package_plugins.POM", pom):
            for version in ("1.2", "1.2.3-rc.1", "v1.2.3", "１.2.3", "1.2.3-SNAPSHOT-SNAPSHOT"):
                with self.subTest(version=version):
                    pom.write_text(f"<project><version>{version}</version></project>")
                    with self.assertRaisesRegex(ValueError, "invalid project version"):
                        project_version()
            pom.write_text("<project><version>1.2.3-SNAPSHOT</version></project>")
            self.assertEqual(project_version(), "1.2.3-SNAPSHOT")
            with self.assertRaisesRegex(ValueError, "stable release tag mismatch"):
                project_version("v1.2.3")

    def test_stable_release_uses_direct_project_version(self):
        pom = self.root / "pom.xml"
        pom.write_text("<project><parent><version>9.9.9</version></parent>"
                       "<version>1.2.3</version></project>")
        with patch("package_plugins.POM", pom):
            self.assertEqual(project_version("v1.2.3"), "1.2.3")
            with self.assertRaises(ValueError):
                project_version("v9.9.9")
            pom.write_text("<project><version>1.2.3-SNAPSHOT</version></project>")
            with self.assertRaises(ValueError):
                project_version("v1.2.3-SNAPSHOT")

    def test_version_and_checksum(self):
        package(self.jar, self.root, verify=self.path)
        self.reject("--tag", "v999.999.999")
        self.build("999.999.999")
        self.reject()
        self.build(project_version())
        self.sum.write_bytes(self.sum.read_bytes().replace(b"threads-mcp", b"other"))
        self.reject()

    def test_reproducibility_and_corruption(self):
        other = package(self.jar, self.root / "other")
        self.assertEqual(self.path.read_bytes(), other.read_bytes())
        self.assertEqual(self.sum.read_bytes(), other.with_suffix(".zip.sha256").read_bytes())
        data = bytearray(self.path.read_bytes())
        data[0] ^= 1
        self.path.write_bytes(data)
        self.reject()

    def test_recomputed_checksum_does_not_authorize_changes(self):
        with ZipFile(self.path) as archive:
            files = {name: archive.read(name) for name in archive.namelist()}
        plugin = json.loads(files["plugin.json"])
        for name, value in [
            ("plugin.json", json.dumps({k: v for k, v in plugin.items() if k != "author"}).encode()),
            ("plugin.json", json.dumps(dict(plugin, license="unknown")).encode()),
            ("plugin.json", json.dumps(dict(plugin, homepage="https://example.org")).encode()),
            ("plugin.json", json.dumps(dict(plugin, repository="https://example.org")).encode()),
            ("plugin.json", b'{"$schema":"invalid"}'),
            ("mcp.json", b'{"token":"fixture-secret"}'),
            ("server/" + JAR, b"other"),
            ("skills/check-threads-mcp/SKILL.md", None),
            ("skills/publish-to-threads/SKILL.md", None),
            ("extra", b"fixture-secret"),
        ]:
            with self.subTest(name=name):
                changed = dict(files)
                if value is None:
                    del changed[name]
                else:
                    changed[name] = value
                write_archive(self.path, changed)
                digest = sha256(self.path.read_bytes()).hexdigest()
                self.sum.write_text(f"{digest}  {self.path.name}\n")
                self.reject()

    def test_jar_constraints(self):
        for name, value in [
            ("../bad", ""), ("/abs", ""), ("C:\\bad", ""), ("dir/" * 20 + "file", ""),
            ("meta-inf/manifest.mf", ""), ("token.json", ""), (".app.json", ""),
            ("link", ""), ("BOOT-INF/classes/application.yml", "access-token: fixture-secret"),
            ("metadata", "asdk_app_" + "a" * 32),
        ]:
            with self.subTest(name=name):
                self.build(project_version())
                with ZipFile(self.jar, "a") as archive:
                    info = ZipInfo(name)
                    if name == "link":
                        info.external_attr = 0o120777 << 16
                    archive.writestr(info, value)
                with self.assertRaises(ValueError):
                    package(self.jar, self.root)
                self.reject()
