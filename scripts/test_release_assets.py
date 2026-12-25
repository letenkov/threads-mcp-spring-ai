"""Simulate a published release without credentials, network or a GitHub repository."""
import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from package_plugins import JAR, package
from release_assets import GitHubRelease, publish, verify


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        pom = self.root / "pom.xml"
        pom.write_text("""<project>
            <version>1.2.3</version>
            <url>https://example.org/project</url>
            <developers><developer><name>Test Author</name><url>https://example.org</url></developer></developers>
            <scm><url>https://example.org/repository</url></scm>
            <licenses><license><name>MIT</name></license></licenses>
        </project>""")
        override = patch("package_plugins.POM", pom)
        override.start()
        self.addCleanup(override.stop)
        self.root = self.root / "dist"
        self.root.mkdir()
        jar = self.root / JAR
        with ZipFile(jar, "w") as archive:
            archive.writestr("META-INF/MANIFEST.MF", "Implementation-Version: 1.2.3\n")
            archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/token/DesktopImport.class", "test")
            archive.writestr("BOOT-INF/classes/ru/letenkov/threadsmcp/service/DesktopPublishingConfiguration.class", "test")
        digest = hashlib.sha256(jar.read_bytes()).hexdigest()
        (self.root / (JAR + ".sha256")).write_text(f"{digest}  {JAR}\n")
        package(jar, self.root)
        self.release = GitHubRelease("example/project", 12, "v1.2.3", "verified")
        self.names = verify(self.root, self.release.tag)
        self.remote = {}
        self.uploads = []
        self.downloads = []
        self.meta = dict(id=12, tag_name="v1.2.3", draft=False, prerelease=False, published_at="today")
        self.commit = "verified"
        self.release.get = self.get
        self.release.upload = self.upload
        self.release.download = self.download

    def get(self, path):
        if path == "git/ref/tags/v1.2.3":
            return {"object": {"type": "tag", "sha": "annotated"}}
        if path == "git/tags/annotated":
            return {"object": {"type": "commit", "sha": self.commit}}
        self.assertEqual(path, "releases/12")
        return dict(self.meta, assets=[dict(id=i, name=n, state="uploaded")
                                      for i, n in enumerate(self.remote)])

    def upload(self, path):
        self.assertNotIn(path.name, self.remote)
        self.uploads.append(path.name)
        self.remote[path.name] = path.read_bytes()

    def download(self, asset_id, path):
        name = list(self.remote)[asset_id]
        self.downloads.append(name)
        path.write_bytes(self.remote[name])

    def test_complete_then_retry(self):
        publish(self.root, self.release)
        self.assertEqual(self.downloads, list(self.names))
        publish(self.root, self.release)
        self.assertEqual(self.uploads, list(self.names))
        self.assertEqual(len(self.remote), 4)

    def test_resume_after_interruption(self):
        def interrupted(path):
            self.upload(path)
            raise ConnectionError()
        self.release.upload = interrupted
        with self.assertRaises(ConnectionError):
            publish(self.root, self.release)
        self.release.upload = self.upload
        publish(self.root, self.release)
        self.assertEqual(self.uploads, list(self.names))

    def test_remote_conflict_before_any_upload(self):
        self.remote[self.names[-1]] = b"conflict"
        with self.assertRaisesRegex(ValueError, "conflict"):
            publish(self.root, self.release)
        self.assertEqual(self.uploads, [])

    def test_corrupted_download(self):
        self.release.download = lambda asset_id, path: path.write_bytes(b"damaged")
        with self.assertRaisesRegex(ValueError, "conflict"):
            publish(self.root, self.release)

    def test_invalid_release_or_moved_tag(self):
        for key, value in [("draft", True), ("prerelease", True), ("published_at", None),
                           ("tag_name", "v2.0.0"), ("id", 99)]:
            with self.subTest(key=key), patch.dict(self.meta, {key: value}):
                with self.assertRaises(ValueError):
                    publish(self.root, self.release)
        self.commit = "moved"
        with self.assertRaises(ValueError):
            publish(self.root, self.release)
        self.assertEqual(self.uploads, [])

    def test_invalid_local_bundle(self):
        for name in self.names:
            with self.subTest(name=name):
                path = self.root / name
                original = path.read_bytes()
                path.write_bytes(original + b"changed")
                with self.assertRaises(ValueError):
                    publish(self.root, self.release)
                path.write_bytes(original)
        (self.root / "extra").touch()
        with self.assertRaises(ValueError):
            publish(self.root, self.release)
        self.assertEqual(self.uploads, [])
