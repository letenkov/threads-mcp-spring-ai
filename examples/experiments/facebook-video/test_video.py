from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.parse import parse_qs

import video_probe as v


class Video(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.answers = ["READ", "UPLOAD", "CREATE"]
        self.responses = [b'{"id":"12"}', b'{"id":"42","username":"demo"}', b'{"id":"34"}',
                          b'{"id":"34"}', b'{"id":"34","source":"https://s.fbcdn.net/a?k=1&b=2"}',
                          b"\x00\x00\x00\x08mdat", b'{"id":"56"}', b'{"status":"IN_PROGRESS"}', b'{"status":"FINISHED"}']
        self.matches = [True, True]

    def workflow(self, vertical=False):
        with patch.object(Path, "home", return_value=self.root), patch.object(v, "clip", return_value=b"\x00\x00\x00\x08mdat"), \
                patch.object(v, "read_desktop", return_value=("42", "threads")), patch("time.sleep"), \
                patch.object(v, "inspect_video", side_effect=self.matches), \
                patch.object(v.probe, "request", side_effect=self.responses) as self.api:
            return v.run("12", "demo", Mock(side_effect=self.answers), lambda _: "fb", vertical)

    def test_video(self):
        data = v.clip(self.root / "sample.mp4")
        self.assertTrue(v.inspect_video(data))
        self.assertLess(data.index(b"moov"), data.index(b"mdat"))
        other = self.root / "other.mp4"
        v.tool("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=black:s=640x360:d=6",
               "-c:v", "libx264", "-movflags", "+faststart", str(other))
        self.assertFalse(v.inspect_video(other.read_bytes()))

    def test_offline(self):
        with patch.object(Path, "home", return_value=self.root), patch.object(v.probe, "request") as api:
            self.assertEqual(v.run(None, None, None, None), "OFFLINE_VIDEO_OK")
            api.assert_not_called()

    def test_finished(self):
        self.assertEqual(self.workflow(), "CONTAINER_FINISHED")
        calls = [c.args for c in self.api.call_args_list]
        self.assertEqual(len(calls), 9)
        self.assertEqual(calls[2][:2], ("graph-video.facebook.com", "/v27.0/12/videos"))
        for k, value in (("published", "false"), ("unpublished_content_type", "DRAFT"), ("no_story", "true")):
            self.assertIn(f'name="{k}"\r\n\r\n{value}\r\n'.encode(), calls[2][3])
        self.assertEqual(calls[5], ("s.fbcdn.net", "/a?k=1&b=2", {}))
        self.assertEqual(calls[6][1], "/v1.0/me/threads")
        self.assertEqual(parse_qs(calls[6][3].decode()), {"video_url":["https://s.fbcdn.net/a?k=1&b=2"],
                                                        "media_type":["VIDEO"]})
        for host, path, headers, *_ in calls:
            self.assertNotIn("publish", path)
            self.assertEqual(headers.get("Authorization"), {"graph.facebook.com":"Bearer fb",
                "graph-video.facebook.com":"Bearer fb", "graph.threads.net":"Bearer threads",
                "s.fbcdn.net":None}[host])
        folder, = self.root.iterdir()
        self.assertEqual((folder / "video-id.txt").read_text(), "34")
        self.assertEqual((folder / "container-id.txt").read_text(), "56")

    def test_denials(self):
        for index, count in enumerate([0, 2, 6]):
            self.answers = ["READ", "UPLOAD", "CREATE"]
            self.answers[index] = "no"
            self.assertIn(self.workflow(), ("CANCELLED", "CONTAINER_CANCELLED"))
            self.assertEqual(self.api.call_count, count)

    def test_wrong_profile(self):
        self.responses[1] = b'{"id":"43","username":"demo"}'
        self.assertEqual(self.workflow(), "THREADS_PROFILE_MISMATCH")
        self.assertEqual(self.api.call_count, 2)

    def test_timeouts(self):
        for index, code in [(6, "CONTAINER"), (2, "UPLOAD")]:
            self.responses[index] = TimeoutError()
            self.assertEqual(self.workflow(), code + "_UNCONFIRMED_DO_NOT_RETRY")
            self.assertEqual(self.api.call_count, index + 1)

    def test_no_source(self):
        self.responses[3:] = [b'{"id":"34"}'] * 24
        self.assertEqual(self.workflow(), "DRAFT_SOURCE_UNAVAILABLE")
        self.assertEqual(self.api.call_count, 27)

    def test_wrong_host(self):
        self.responses[4] = b'{"id":"34","source":"https://example.org/a"}'
        self.assertEqual(self.workflow(), "CDN_URL_REJECTED")
        self.assertEqual(self.api.call_count, 5)

    def test_mismatch(self):
        self.matches[1] = False
        self.assertEqual(self.workflow(), "VIDEO_MISMATCH")
        self.assertEqual(self.api.call_count, 6)

    def test_error(self):
        self.responses[7] = b'{"status":"ERROR"}'
        self.assertEqual(self.workflow(), "CONTAINER_ERROR")
        self.assertEqual(self.api.call_count, 8)

    def test_existing_container_one_get(self):
        folder = self.root / "threads-video-test"
        folder.mkdir()
        (folder / "container-id.txt").write_text("56")
        with patch.object(Path, "home", return_value=self.root), \
                patch.object(v, "read_desktop", return_value=("42","test")), \
                patch.object(v.probe, "request", return_value=b'{"id":"56","status":"ERROR","error_message":"FAILED_DOWNLOADING_VIDEO"}') as api, \
                patch("builtins.print") as output:
            self.assertEqual(v.diagnose(folder.name, lambda _: "READ"), "CONTAINER_ERROR")
            api.assert_called_once_with("graph.threads.net", "/v1.0/56?fields=status,error_message",
                                        {"Authorization":"Bearer test"})
            output.assert_called_once_with("THREADS_REASON", "FAILED_DOWNLOADING_VIDEO", flush=True)

    def test_hide_raw_details(self):
        with patch("builtins.print") as output:
            self.assertEqual(v.container_status(lambda _: {"status":"ERROR","error_message":"https://example.org/a?k=x"}, "56"), "ERROR")
            output.assert_called_once_with("THREADS_REASON_FILTERED", flush=True)

    def test_status_denied(self):
        folder = self.root / "threads-video-test"
        folder.mkdir()
        (folder / "container-id.txt").write_text("56")
        with patch.object(Path, "home", return_value=self.root), patch.object(v, "read_desktop") as read:
            self.assertEqual(v.diagnose(folder.name, lambda _: "NO"), "CANCELLED")
            self.assertEqual(v.diagnose("../invalid", lambda _: "READ"), "INVALID_FOLDER")
            read.assert_not_called()

    def test_mp4_boxes(self):
        def box(kind, data):
            return (len(data)+8).to_bytes(4, "big") + kind + data
        track = box(b"trak", box(b"edts", box(b"elst", b"test")))
        self.assertTrue(v.has_edit_list(box(b"moov", track)))
        self.assertFalse(v.has_edit_list(box(b"mdat", track)))
        with self.assertRaises(ValueError):
            v.has_edit_list(b"\0\0\0\x04moov")

    def test_incompatible_draft_skips_create(self):
        with patch.object(v, "has_edit_list", side_effect=[False, True]):
            self.assertEqual(self.workflow(), "DRAFT_EDIT_LIST_UNSUPPORTED")
            self.assertEqual(self.api.call_count, 6)

    def test_error_message_states(self):
        for fields, labels in [
            ({}, ("THREADS_REASON_MISSING",)),
            ({"error_message": None}, ("THREADS_REASON_EMPTY",)),
            ({"error_message": "  "}, ("THREADS_REASON_EMPTY",)),
            ({"error_message": {"message": "secret"}}, ("THREADS_REASON_NON_TEXT",)),
            ({"error_message": "Unexpected edit list: private"}, ("THREADS_REASON_FILTERED", "EDIT_LIST")),
            ({"error_message": "Download failed: https://example.org/?private"}, ("THREADS_REASON_FILTERED", "DOWNLOAD")),
            ({"error_message": "unsupported codec: private"}, ("THREADS_REASON_FILTERED", "FORMAT", "UNSUPPORTED")),
        ]:
            with self.subTest(labels=labels), patch("builtins.print") as output:
                v.container_status(lambda _: {"status": "ERROR", **fields}, "56")
                output.assert_called_once_with(*labels, flush=True)

    def test_error_hints(self):
        self.assertEqual(v.reason_hints('Ошибка обработки видео. Код: 1234'), ["PROCESSING", "CODE_1234"])
        self.assertEqual(v.reason_hints('{"code": 100, "error_subcode": 2207001}'),
                         ["CODE_100", "SUBCODE_2207001"])
        self.assertEqual(v.reason_hints("2207001"), ["NUMERIC_2207001"])
        self.assertEqual(v.reason_hints("Could not fetch video. HTTP 403"), ["DOWNLOAD", "HTTP_403"])
        self.assertEqual(v.reason_hints("https://example.org/format?code=432"), [])
        self.assertEqual(v.reason_hints("Private 10000000000000001"), [])

    def test_unknown_reason_is_an_explicit_meta_code(self):
        with patch("builtins.print") as output:
            result = v.container_status(lambda _: {"status": "ERROR", "error_message": "UNKNOWN"}, "56")
            self.assertEqual(result, "ERROR")
            output.assert_called_once_with("THREADS_REASON", "UNKNOWN", flush=True)

    def test_vertical_clip_and_missing_audio(self):
        path = self.root / "vertical.mp4"
        data = v.clip(path, True)
        self.assertFalse(v.has_edit_list(data))
        self.assertLess(data.index(b"moov"), data.index(b"mdat"))
        self.assertTrue(v.inspect_video(data, True))
        self.assertFalse(v.inspect_video(data, False))
        silent = self.root / "silent.mp4"
        v.tool("ffmpeg", "-v", "error", "-i", str(path), "-an", "-c:v", "copy",
               "-movflags", "+faststart", "-use_editlist", "0", str(silent))
        self.assertFalse(v.inspect_video(silent.read_bytes(), True))

    def test_vertical_edit_list_blocks_container(self):
        with patch.object(v, "has_edit_list", side_effect=[False, True]):
            self.assertEqual(self.workflow(True), "DRAFT_EDIT_LIST_UNSUPPORTED")
            self.assertEqual(self.api.call_count, 6)

    def test_vertical_container(self):
        self.assertEqual(self.workflow(True), "CONTAINER_FINISHED")
        self.assertEqual(self.api.call_count, 9)
        self.assertNotIn("threads_publish", str(self.api.call_args_list))

    def existing(self, answer="CREATE", data=b"saved", owner="12", create=b'{"id":"56"}'):
        folder = self.root / "threads-video-test"
        if not folder.exists():
            folder.mkdir(mode=0o700)
            (folder / "video-id.txt").write_text("34")
            (folder / "original.mp4").write_bytes(b"original")
            (folder / "facebook.mp4").write_bytes(b"saved")
        responses = self.responses[:2] + [
            ('{"id":"34","from":{"id":"%s"},"source":"https://s.fbcdn.net/a?k=1&b=2"}' % owner).encode(),
            data, create, b'{"id":"56","status":"FINISHED"}']
        self.prompts = Mock(side_effect=["READ", answer])
        with patch.object(Path, "home", return_value=self.root), patch("time.sleep"), \
                patch.object(v, "read_desktop", return_value=("42", "threads")), \
                patch.object(v, "inspect_video", return_value=True), \
                patch.object(v, "has_edit_list", side_effect=lambda b: b == b"saved"), \
                patch.object(v.probe, "request", side_effect=responses) as self.api:
            return v.run("12", "demo", self.prompts, lambda _: "fb", True, folder.name)

    def test_existing_draft_single_write(self):
        self.assertEqual(self.existing(), "CONTAINER_FINISHED")
        calls = [c.args for c in self.api.call_args_list]
        self.assertEqual([c[1] for c in calls], ["/v27.0/me?fields=id", "/v1.0/me?fields=id,username",
                         "/v27.0/34?fields=id,source,from", "/a?k=1&b=2", "/v1.0/me/threads",
                         "/v1.0/56?fields=status,error_message"])
        self.assertEqual([c[1] for c in calls if len(c) > 3 and c[3]], ["/v1.0/me/threads"])
        self.assertEqual(calls[3][2], {})
        self.assertEqual(parse_qs(calls[4][3].decode()), {"media_type":["VIDEO"],"video_url":["https://s.fbcdn.net/a?k=1&b=2"]})
        self.assertIn("Edit List", self.prompts.call_args.args[0])
        self.assertEqual(self.existing(), "PREVIOUS_ATTEMPT_DO_NOT_RETRY")
        self.api.assert_not_called()

    def test_existing_decline(self):
        self.assertEqual(self.existing(answer="no"), "CONTAINER_CANCELLED")
        self.assertEqual(self.api.call_count, 4)
        self.assertFalse((self.root / "threads-video-test/create-attempt.txt").exists())

    def test_existing_different_owner(self):
        self.assertEqual(self.existing(owner="13"), "DRAFT_OWNER_UNVERIFIED")
        self.assertEqual(self.api.call_count, 3)

    def test_existing_changed_file(self):
        self.assertEqual(self.existing(data=b"other"), "DRAFT_BYTES_CHANGED")
        self.assertEqual(self.api.call_count, 4)
        self.assertEqual((self.root / "threads-video-test/facebook.mp4").read_bytes(), b"saved")

    def test_existing_uncertain_write(self):
        self.assertEqual(self.existing(create=TimeoutError()), "CONTAINER_UNCONFIRMED_DO_NOT_RETRY")
        self.assertEqual(self.existing(), "PREVIOUS_ATTEMPT_DO_NOT_RETRY")
        self.api.assert_not_called()
