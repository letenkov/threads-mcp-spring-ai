import unittest
from unittest.mock import Mock
from urllib.parse import parse_qs, urlsplit

from m8ven_report import report

SHA = "a" * 40
READING = dict(commit_read=True, current=True, matches_requested_commit=True,
               commit_sha=SHA, trust_grade="B", grade="A", verdict="yellow")


class M8venReportTest(unittest.TestCase):
    def test_exact_commit_and_trust_grade(self):
        fetch = Mock(return_value=READING)
        text = report(SHA, fetch)
        fetch.assert_called_once()
        url = urlsplit(fetch.call_args.args[0])
        self.assertEqual((url.scheme, url.netloc, url.path), ("https", "m8ven.ai", "/api/mcp/score"))
        self.assertEqual(parse_qs(url.query), {
            "url": ["https://github.com/letenkov/threads-mcp-spring-ai"], "commit": [SHA]})
        self.assertIn("**B** (yellow), unchanged", text)
        self.assertIn(SHA, text)

    def test_grade_change(self):
        for grade, direction in [("A", "higher"), ("C", "lower"), ("F", "lower")]:
            text = report(SHA, Mock(return_value=dict(READING, trust_grade=grade)))
            self.assertIn(direction, text)

    def test_never_attribute_a_different_or_ungraded_reading(self):
        for fields in [dict(current=False), dict(commit_sha="b" * 40), dict(commit_read=False),
                       dict(matches_requested_commit=False), dict(current="true"),
                       dict(trust_grade=None), dict(verdict="pending"), dict(verdict="injected")]:
            with self.subTest(fields=fields):
                text = report(SHA, Mock(return_value=dict(READING, **fields)))
                self.assertNotIn("**", text)
                self.assertNotIn("injected", text)

    def test_unavailable(self):
        for error in [TimeoutError(), ValueError("private"), OSError("private")]:
            fetch = Mock(side_effect=error)
            text = report(SHA, fetch)
            self.assertIn("unavailable", text)
            self.assertNotIn("private", text)
            fetch.assert_called_once()

    def test_reject_invalid_sha_before_lookup(self):
        fetch = Mock()
        with self.assertRaises(ValueError):
            report("main", fetch)
        fetch.assert_not_called()
