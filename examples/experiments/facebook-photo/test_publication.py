import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import probe
from publication import Trial

PROFILE = b'{"id":"42","username":"demo"}'
READY = b'{"status":"FINISHED"}'
POST = b'{"id":"78","username":"demo","media_type":"IMAGE","media_url":"https://s.cdninstagram.com/b"}'


class Publication(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        home = patch.object(Path, "home", return_value=Path(temp.name))
        home.start()
        self.addCleanup(home.stop)
        self.answers = ["READ", "UPLOAD", "CREATE", "PUBLISH", "DELETE"]
        self.responses = [b'{"id":"12"}', PROFILE, b'{"id":"34"}',
            b'{"images":[{"source":"https://s.fbcdn.net/a"}]}', probe.test_card(),
            b'{"id":"56"}', READY, PROFILE, READY, b'{"id":"78"}', POST, b"card",
            b'{"success":true}', POST, b"card"]

    def workflow(self):
        self.api = Mock(side_effect=self.responses)
        with patch("probe.request", self.api), patch("container_check.read_desktop", return_value=("42","threads")), \
                patch("container_check.inspect_card", return_value="JPEG MATCH"):
            return probe.run("12", "facebook", Mock(side_effect=self.answers), "demo", True, True)

    def test_one_post_delete_only_new_photo_and_read_twice(self):
        self.assertEqual(self.workflow(), "POST_MATCH_AFTER_DELETE")
        calls = self.api.call_args_list
        self.assertEqual(len(calls), 15)
        self.assertEqual(calls[9].args, ("graph.threads.net", "/v1.0/me/threads_publish",
            {"Authorization":"Bearer threads","Content-Type":"application/x-www-form-urlencoded"}, b"creation_id=56"))
        self.assertEqual(calls[12].args, ("graph.facebook.com", "/v27.0/34", {"Authorization":"Bearer facebook"}))
        self.assertEqual(calls[12].kwargs, {"delete": True})
        self.assertEqual(calls[11].args, ("s.cdninstagram.com", "/b", {}))
        self.assertEqual(calls[10], calls[13])
        self.assertEqual(calls[11], calls[14])
        self.assertEqual(self.workflow(), "PREVIOUS_ATTEMPT_DO_NOT_RETRY")
        self.assertEqual(self.api.call_count, 1)
        trial = Trial(None, "demo", None, Mock(return_value="PNG MATCH"))
        read = Mock(return_value={"id":"78","username":"demo","media_type":"IMAGE","media_url":"unused"})
        self.assertEqual(trial.recheck(read, None), "POST_MATCH")
        read.assert_called_once_with("/78?fields=id,username,media_type,media_url")

    def test_declined(self):
        self.answers[3] = "no"
        self.assertEqual(self.workflow(), "PUBLISH_CANCELLED")
        self.assertEqual(self.api.call_count, 7)

    def test_changed_account(self):
        self.responses[7] = b'{"id":"41","username":"demo"}'
        self.assertEqual(self.workflow(), "THREADS_PROFILE_MISMATCH")
        self.assertEqual(self.api.call_count, 8)

    def test_unknown(self):
        self.responses[9] = TimeoutError()
        self.assertEqual(self.workflow(), "PUBLISH_UNKNOWN_DO_NOT_RETRY")
        self.assertEqual(self.api.call_count, 10)
        self.assertEqual(self.workflow(), "PREVIOUS_ATTEMPT_DO_NOT_RETRY")

    def test_block_external_host(self):
        self.responses[10] = POST.replace(b"cdninstagram.com", b"example.org")
        self.assertEqual(self.workflow(), "PUBLISHED_READ_UNVERIFIED")
        self.assertEqual(self.api.call_count, 11)

    def test_retain(self):
        self.answers[-1] = ""
        self.assertEqual(self.workflow(), "POST_MATCH_SOURCE_RETAINED")
        self.assertEqual(self.api.call_count, 12)

    def test_delete_timeout(self):
        self.responses[12] = TimeoutError()
        self.assertEqual(self.workflow(), "PUBLISHED_DELETE_UNCONFIRMED_DO_NOT_RETRY")
        self.assertEqual(self.api.call_count, 13)

    def test_missing_after_delete(self):
        self.responses[13] = TimeoutError()
        self.assertEqual(self.workflow(), "PUBLISHED_DELETE_ACK_READ_UNVERIFIED")
        self.assertEqual(self.api.call_count, 14)
