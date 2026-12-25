import unittest
from unittest.mock import patch
import probe


@patch("probe.request")
class ProbeTests(unittest.TestCase):
    def run_probe(self, mock, responses, consent="UPLOAD"):
        mock.side_effect = [b'{"id":"12"}'] + responses
        return probe.run("12", "dummy", lambda _: consent)

    def test_denied(self, mock):
        self.assertEqual(self.run_probe(mock, [], "no"), "CANCELLED")
        self.assertEqual(mock.call_count, 1)

    def test_wrong_page(self, mock):
        mock.return_value = b'{"id":"13"}'
        self.assertEqual(probe.run("12", "dummy", lambda _: "UPLOAD"), "PAGE_MISMATCH")
        self.assertEqual(mock.call_count, 1)

    def test_timeout(self, mock):
        self.assertEqual(self.run_probe(mock, [TimeoutError()]), "UPLOAD_UNCONFIRMED_DO_NOT_RETRY")
        self.assertEqual(mock.call_count, 2)

    def test_no_images(self, mock):
        self.assertEqual(self.run_probe(mock, [b'{"id":"34"}', b'{}']), "UPLOADED_METADATA_UNAVAILABLE")
        self.assertEqual(mock.call_count, 3)

    def test_upload_and_anonymous_read(self, mock):
        result = self.run_probe(mock, [b'{"id":"34"}',
            b'{"images":[{"source":"https://s.fbcdn.net/a?k=123"}]}', probe.test_card()])
        self.assertEqual(result, "CDN_EXACT_MATCH")
        self.assertEqual(mock.call_count, 4)
        host, path, headers, body = mock.call_args_list[1].args
        self.assertEqual((host, path), ("graph.facebook.com", "/v27.0/12/photos"))
        self.assertEqual(headers["Authorization"], "Bearer dummy")
        self.assertIn(b'name="published"\r\n\r\nfalse\r\n', body)
        self.assertIn(b'name="temporary"\r\n\r\ntrue\r\n', body)
        self.assertIn(probe.test_card(), body)
        self.assertEqual(mock.call_args.args, ("s.fbcdn.net", "/a?k=123", {}))

    def test_invalid_urls(self, mock):
        for url in ("http://s.fbcdn.net/a", "https://s.fbcdn.net.example.org/a",
                    "https://a@b.fbcdn.net/a", "https://127.0.0.1/a", "https://s.fbcdn.net:444/a"):
            self.assertEqual(probe.anonymous_read(url), "CDN_URL_REJECTED")
        mock.assert_not_called()

    def test_changed_bytes(self, mock):
        mock.return_value = b"\xff\xd8\xff"
        self.assertEqual(probe.anonymous_read("https://s.fbcdn.net/a"), "CDN_IMAGE_HEADER_ONLY")


if __name__ == "__main__":
    unittest.main()
