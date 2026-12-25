import json
import subprocess
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock
from urllib.parse import parse_qs

import container_check as cc
import probe


class LocalChecks(unittest.TestCase):
    def test_decode(self):
        self.assertIn("PNG 640x360", cc.inspect_card(probe.test_card()))
        original = probe.test_card()
        self.assertTrue(cc.inspect_card(original).endswith("max_delta=0 MATCH"))
        self.assertEqual(cc.inspect_card(original[:24]), "DECODE_FAILED")

    def test_jpeg_seam(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "Jpeg.java"
            source.write_text("""import javax.imageio.ImageIO;
class Jpeg { public static void main(String[] args) throws Exception {
    ImageIO.write(ImageIO.read(System.in), "jpeg", System.out);
}}""")
            jpeg = subprocess.run(["java", str(source)], input=probe.test_card(),
                                  capture_output=True, check=True, timeout=20).stdout
            report = cc.inspect_card(jpeg)
            self.assertTrue(report.startswith("JPEG 640x360 ") and report.endswith(" MATCH"), report)

    def test_other_pixels(self):
        import zlib
        compress = zlib.compress
        with patch("probe.zlib.compress", lambda raw: compress(raw.replace(b"\x50\xdc", b"\x00\x11"))):
            changed = probe.test_card()
        self.assertTrue(cc.inspect_card(changed).endswith(" MISMATCH"))

    def test_compare_without_threads(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(Path, "home", return_value=Path(tmp)):
            data = probe.test_card() + b"extra"
            with patch("probe.request", side_effect=[b'{"id":"12"}', b'{"id":"34"}',
                       b'{"images":[{"source":"https://s.fbcdn.net/a"}]}', data]) as mock, \
                    patch("container_check.inspect_card", return_value="PNG MATCH"):
                self.assertEqual(probe.run("12", "dummy", lambda _: "UPLOAD", save=True), "CARD_MATCH")
            self.assertEqual(mock.call_count, 4)
            folder, = Path(tmp).iterdir()
            self.assertEqual((folder / "original.png").read_bytes(), probe.test_card())
            self.assertEqual((folder / "facebook.png").read_bytes(), data)
            self.assertEqual(folder.stat().st_mode & 0o077, 0)

    def test_local_store(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(Path, "home", return_value=Path(tmp)):
            directory = Path(tmp) / ".threads-mcp"
            directory.mkdir(mode=0o700)
            target = directory / "token.json"
            target.write_text(json.dumps(dict(version=2, ownerId="42", token="dummy")))
            target.chmod(0o600)
            self.assertEqual(cc.read_desktop(), ("42", "dummy"))
            target.chmod(0o644)
            with self.assertRaises(ValueError):
                cc.read_desktop()
            target.rename(directory / "copy")
            target.symlink_to(directory / "copy")
            with self.assertRaises(OSError):
                cc.read_desktop()


class Workflow(unittest.TestCase):
    def setUp(self):
        self.api = Mock()
        self.answers = ["READ", "UPLOAD", "CREATE"]
        self.responses = [b'{"id":"12"}', b'{"id":"42","username":"demo"}', b'{"id":"34"}',
            b'{"images":[{"source":"https://s.fbcdn.net/a?k=1&b=2"}]}', probe.test_card(),
            b'{"id":"56"}', b'{"status":"IN_PROGRESS"}', b'{"status":"FINISHED"}']
        self.report = ["PNG MATCH", "JPEG MATCH"]

    def workflow(self):
        self.api.side_effect = self.responses
        with patch("probe.request", self.api), patch("container_check.time.sleep"), \
                patch("container_check.read_desktop", return_value=("42", "threads")), \
                patch("container_check.inspect_card", side_effect=self.report):
            return probe.run("12", "facebook", Mock(side_effect=self.answers), "demo")

    def test_finished(self):
        self.assertEqual(self.workflow(), "CONTAINER_FINISHED")
        calls = [c.args for c in self.api.call_args_list]
        self.assertEqual([a[1] for a in calls], ["/v27.0/me?fields=id", "/v1.0/me?fields=id,username",
            "/v27.0/12/photos", "/v27.0/34?fields=images", "/a?k=1&b=2", "/v1.0/me/threads",
            "/v1.0/56?fields=status", "/v1.0/56?fields=status"])
        for host, _, headers, *_ in calls:
            self.assertEqual(headers.get("Authorization"), {"graph.facebook.com":"Bearer facebook",
                "graph.threads.net":"Bearer threads", "s.fbcdn.net":None}[host])
        self.assertEqual(parse_qs(calls[5][3].decode()), {"image_url":["https://s.fbcdn.net/a?k=1&b=2"],
                                                        "media_type":["IMAGE"]})

    def test_wrong_owner(self):
        self.responses[1] = b'{"id":"22","username":"demo"}'
        self.assertEqual(self.workflow(), "THREADS_PROFILE_MISMATCH")
        self.assertEqual(self.api.call_count, 2)

    def test_cancel(self):
        self.answers[-1] = "no"
        self.assertEqual(self.workflow(), "CONTAINER_CANCELLED")
        self.assertEqual(self.api.call_count, 5)

    def test_wrong_image(self):
        self.report[-1] = "JPEG MISMATCH"
        self.assertEqual(self.workflow(), "CARD_NOT_VERIFIED")
        self.assertEqual(self.api.call_count, 5)

    def test_timeout(self):
        self.responses[5] = TimeoutError()
        self.assertEqual(self.workflow(), "CONTAINER_UNCONFIRMED_DO_NOT_RETRY")
        self.assertEqual(self.api.call_count, 6)

    def test_error(self):
        self.responses[6] = b'{"status":"ERROR"}'
        self.assertEqual(self.workflow(), "CONTAINER_ERROR")
        self.assertEqual(self.api.call_count, 7)

    def test_limit(self):
        self.responses[6:] = [b'{"status":"IN_PROGRESS"}'] * 12
        self.assertEqual(self.workflow(), "CONTAINER_STILL_PROCESSING")
        self.assertEqual(self.api.call_count, 18)
