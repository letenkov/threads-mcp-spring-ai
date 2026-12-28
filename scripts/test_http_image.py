"""Offline publication checks with synthetic GitHub release and package metadata."""
import hashlib
from pathlib import Path
import tempfile
import unittest

from subprocess import CompletedProcess
from unittest.mock import patch

from http_image import existing_digest, plan, release_tag, series_target, verify_release
from package_plugins import JAR
from release_version import matches_release


SHA_TAG = "sha-" + "a" * 40
DIGEST = "sha256:" + "b" * 64
VERSION = "1.2.3"


class HttpImageTests(unittest.TestCase):
    def test_release_requires_matching_stable_ref(self):
        env = {"GITHUB_EVENT_NAME": "release", "GITHUB_REF": "refs/tags/v1.2.3"}
        self.assertEqual(release_tag(dict(env, RELEASE_TAG="v1.2.3")), "v1.2.3")
        for tag in ("", "v1.2.4", "v1.2.3-rc1"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                release_tag(dict(env, RELEASE_TAG=tag))
        with self.assertRaises(ValueError):
            release_tag(dict(env, GITHUB_REF="refs/heads/main", RELEASE_TAG="v1.2.3"))
        with self.assertRaises(ValueError):
            release_tag(dict(env, GITHUB_REF="refs/tags/v1.2.3-rc1", RELEASE_TAG="v1.2.3-rc1"))

    def test_manual_run_can_still_publish_by_commit_or_version(self):
        env = {"GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_REF": "refs/heads/main"}
        self.assertEqual(release_tag(env), "")
        self.assertEqual(release_tag(dict(env, RELEASE_TAG="v1.2.3")), "v1.2.3")

    @patch("http_image.existing_digest")
    def test_commit_only(self, lookup):
        lookup.return_value = DIGEST
        self.assertEqual(plan(SHA_TAG, ""), (DIGEST, False))
        lookup.assert_called_once_with(SHA_TAG)

    @patch("http_image.existing_digest")
    def test_create_version_after_build_or_retry(self, lookup):
        for digest in ["", DIGEST]:
            lookup.side_effect = [digest, ""]
            self.assertEqual(plan(SHA_TAG, VERSION), (digest, True))

    @patch("http_image.existing_digest", return_value=DIGEST)
    def test_matching_version_is_idempotent(self, lookup):
        self.assertEqual(plan(SHA_TAG, VERSION), (DIGEST, False))

    @patch("http_image.existing_digest")
    def test_never_replace_another_version(self, lookup):
        for digest in ["", "sha256:" + "c" * 64]:
            lookup.side_effect = [digest, DIGEST]
            with self.assertRaisesRegex(ValueError, "another image"):
                plan(SHA_TAG, VERSION)

    @patch("http_image.subprocess.run")
    def test_registry_lookup(self, run):
        index = b'{"manifests":[{}]}'
        run.return_value = CompletedProcess([], 0, index)
        self.assertEqual(existing_digest(VERSION), "sha256:" + hashlib.sha256(index).hexdigest())
        run.return_value = CompletedProcess([], 0, b'{}')
        with self.assertRaises(ValueError):
            existing_digest(VERSION)
        run.return_value = CompletedProcess([], 1, b"", b"ERROR: ghcr.io/letenkov/threads-mcp:1.2.3: not found\n")
        self.assertEqual(existing_digest(VERSION), "")
        for error in [b"unauthorized", b"host not found", b"timeout"]:
            run.return_value = CompletedProcess([], 1, b"", error)
            with self.assertRaises(RuntimeError):
                existing_digest(VERSION)

    @patch("http_image.existing_digest", return_value="")
    def test_first_series_tag(self, lookup):
        self.assertEqual(series_target("0.9.0", "", ["v0.9.0", "v0.9.1-rc1", "v0.10.0"]), "0.9")
        lookup.assert_called_once_with("0.9")

    @patch("http_image.existing_digest", return_value=DIGEST)
    def test_advance_series_numerically(self, lookup):
        self.assertEqual(series_target("0.9.10", "", ["v0.9.9"]), "0.9")

    @patch("http_image.existing_digest", return_value=DIGEST)
    def test_no_series_rollback(self, lookup):
        self.assertEqual(series_target("0.9.9", "", ["v0.9.10"]), "")

    @patch("http_image.existing_digest", return_value=DIGEST)
    def test_series_retry_is_idempotent(self, lookup):
        self.assertEqual(series_target("0.9.0", DIGEST, ["v0.9.0"]), "")

    @patch("http_image.existing_digest", side_effect=[DIGEST, ""])
    def test_unknown_series_is_preserved(self, lookup):
        with self.assertRaisesRegex(ValueError, "refusing"):
            series_target("0.9.1", "", ["v0.9.0"])

    @patch("http_image.existing_digest", return_value="")
    def test_unpublished_newer_patch_does_not_block_series(self, lookup):
        self.assertEqual(series_target("0.9.0", DIGEST, ["v0.9.1"]), "0.9")

    def test_exact_stable_tags_only(self):
        for tag in ["latest", "1.2", "v1.2", "v1.2.3-rc1", "v1.2.4", "v1.2.3\n"]:
            self.assertFalse(matches_release(VERSION, tag))
        self.assertTrue(matches_release(VERSION, "v1.2.3"))

    def test_published_jar_must_match(self):
        with tempfile.TemporaryDirectory() as work:
            jar = Path(work) / JAR
            jar.write_bytes(b"fixture")
            asset = {"name": JAR, "state": "uploaded",
                     "digest": "sha256:" + hashlib.sha256(b"fixture").hexdigest()}
            release = {"tag_name": "v1.2.3", "published_at": "2026-01-01", "draft": False,
                       "prerelease": False, "assets": [asset]}
            verify_release("v1.2.3", release, jar)
            for change in [{"draft": True}, {"prerelease": True}, {"published_at": None},
                           {"tag_name": "v2.0.0"}, {"assets": []}, {"assets": [asset, asset]},
                           {"assets": [dict(asset, state="new")]}]:
                with self.assertRaises(ValueError):
                    verify_release("v1.2.3", dict(release, **change), jar)
            jar.write_bytes(b"different")
            with self.assertRaisesRegex(ValueError, "JAR"):
                verify_release("v1.2.3", release, jar)
