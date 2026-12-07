"""HTTP client and export archives against a mocked Tolgee (never the real service)."""

import json
import unittest
import urllib.error

from support import API_KEY, FakeTolgee, RepoTestCase, make_zip

import archive
from client import ApiError, AuthError, Response, Tolgee


def client(fake, **kw):
    return Tolgee(
        "https://tolgee.test",
        fake.project_id,
        kw.pop("key", API_KEY),
        transport=fake,
        sleep=lambda _s: None,
        **kw,
    )


class ClientTest(unittest.TestCase):
    def test_retries_rate_limit_using_retry_after_body(self):
        fake = FakeTolgee()
        waits = []
        fake.failures = [
            Response(429, {}, json.dumps({"message": "rate_limited", "retryAfter": 2500}).encode())
        ]
        tolgee = Tolgee("https://tolgee.test", 1, API_KEY, transport=fake, sleep=waits.append)
        self.assertEqual(tolgee.project()["useNamespaces"], True)
        self.assertIn(2.5, waits)

    def test_rate_limit_that_never_ends(self):
        fake = FakeTolgee()
        fake.failures = [Response(429, {}, b'{"retryAfter": 10}')] * 10
        with self.assertRaises(ApiError) as caught:
            client(fake).project()
        self.assertEqual(caught.exception.status, 429)
        self.assertIn("rate limit", str(caught.exception))

    def test_busy_server_and_network_failures_are_retried(self):
        fake = FakeTolgee()
        fake.failures = [
            Response(503, {"retry-after": "5"}, b""),
            urllib.error.URLError("connection refused"),
            TimeoutError("timed out"),
            Response(502, {}, b""),
        ]
        self.assertEqual(client(fake).project()["name"], "test")
        self.assertEqual(len(fake.log), 5)

    def test_network_down(self):
        fake = FakeTolgee()
        fake.failures = [urllib.error.URLError("no route")] * 10
        with self.assertRaises(ApiError) as caught:
            client(fake).project()
        self.assertIn("cannot reach Tolgee", str(caught.exception))

    def test_authentication_errors_name_the_scopes_never_the_key(self):
        fake = FakeTolgee()
        with self.assertRaises(AuthError) as caught:
            client(fake, key="tgpak_wrong_key").project()
        self.assertEqual(caught.exception.status, 401)
        self.assertNotIn("tgpak_wrong_key", str(caught.exception))
        fake.failures = [Response(403, {}, b'{"code": "operation_not_permitted"}')]
        with self.assertRaises(AuthError) as caught:
            client(fake, access="write").project()
        self.assertIn("keys.create", str(caught.exception))
        self.assertNotIn(API_KEY, repr(client(fake)))

    def test_https_required(self):
        with self.assertRaises(ApiError):
            Tolgee("http://tolgee.example.org", 1, API_KEY)
        Tolgee("http://localhost:8080", 1, API_KEY)

    def test_translations_follow_the_cursor(self):
        fake = FakeTolgee()
        for i in range(600):
            fake.add_key(f"k{i}", {"en": str(i)})
        keys = client(fake).translations(["en"])
        self.assertEqual(len(keys), 600)
        self.assertEqual(len([e for e in fake.log if e[1].endswith("/translations")]), 3)

    def test_create_existing_key_is_not_an_error(self):
        fake = FakeTolgee()
        fake.add_key("a", {"en": "A"})
        self.assertIsNone(client(fake).create_key({"name": "a", "isPlural": False}))

    def test_empty_export(self):
        self.assertIsNone(client(FakeTolgee()).export({"filterState": ["REVIEWED"]}))


class ArchiveTest(unittest.TestCase):
    def test_reads_flat_files(self):
        data = make_zip({"fr.json": '{"a": "b"}', "pt-BR.json": "{}"})
        self.assertEqual(archive.read_export(data), {"fr": {"a": "b"}, "pt-BR": {}})

    def test_refuses_path_traversal_and_odd_names(self):
        for name in [
            "../fr.json",
            "/etc/fr.json",
            "a/../../fr.json",
            "C:/fr.json",
            "dir\\fr.json",
            "ns/fr.json",
            "fr.txt",
        ]:
            with self.subTest(name=name), self.assertRaises(archive.ArchiveError):
                archive.read_export(make_zip({name: "{}"}))

    def test_refuses_malformed_archives(self):
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(b"not a zip")
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(b"PK\x03\x04 truncated")
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(make_zip({"fr.json": "{not json"}))
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(make_zip({"fr.json": '{"nested": {"a": "b"}}'}))

    def test_refuses_zip_bombs(self):
        data = make_zip({"fr.json": '{"a": "' + "x" * 2_000_000 + '"}'})
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(data)

    def test_too_many_files(self):
        data = make_zip({f"l{i}.json": "{}" for i in range(archive.MAX_MEMBERS + 1)})
        with self.assertRaises(archive.ArchiveError):
            archive.read_export(data)


class CredentialsTest(RepoTestCase):
    def test_missing_credentials(self):
        code, out = self.cli("push", "--project", "server", env={"TEST_SERVER_PROJECT_ID": "37115"})
        self.assertEqual(code, 3)
        self.assertIn("TEST_SERVER_API_KEY", out)
        self.assertEqual(self.server.log, [])

    def test_wrong_key(self):
        env = dict(self.env, TEST_APP_API_KEY="tgpak_revoked")
        code, out = self.cli("pull", "--project", "app", env=env)
        self.assertEqual(code, 4)
        self.assertIn("refused the API key", out)
        self.assertNotIn("tgpak_revoked", out)


if __name__ == "__main__":
    unittest.main()
