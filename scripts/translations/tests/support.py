"""Test helpers: an in-memory Tolgee (mocked API, never the real service) and a small
repository with the same layout as Zukan's."""

from __future__ import annotations

import io
import json
import os
import shutil
import sys
import tempfile
import textwrap
import unittest
import urllib.parse
import zipfile
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import sync  # noqa: E402
from client import Response  # noqa: E402

API_KEY = "tgpak_test_secret_value"


class FakeTolgee:
    """Enough of Tolgee's REST API for the tool, with its documented behaviors: states,
    outdated flag and REVIEWED → TRANSLATED when the base text changes, export of the
    chosen states only, 400 no_exported_result, 429 with retryAfter in the body."""

    def __init__(
        self, project_id: int = 1, languages=("en", "fr", "de", "es"), namespaces: bool = True
    ):
        self.project_id = project_id
        self.languages = [
            {"id": i + 1, "tag": t, "name": t, "base": i == 0} for i, t in enumerate(languages)
        ]
        self.keys: list[dict] = []
        self.next_id = 1
        self.use_namespaces = namespaces
        self.auto_translation = [
            {
                "languageId": None,
                "usingTranslationMemory": False,
                "usingMachineTranslation": False,
                "enableForImport": False,
            }
        ]
        self.failures: list = []  # Response or exception, returned before the real answer
        self.log: list[tuple[str, str]] = []
        self.page_size_seen = []

    # --- helpers for tests -------------------------------------------------------------

    def key(self, name: str, namespace: str = "") -> dict | None:
        return next(
            (k for k in self.keys if k["name"] == name and k["namespace"] == namespace), None
        )

    def add_key(self, name, translations, namespace="", plural=False, states=None):
        key = {
            "id": self._id(),
            "name": name,
            "namespace": namespace,
            "isPlural": plural,
            "pluralArgName": "count" if plural else None,
            "translations": {},
        }
        for lang, text in translations.items():
            state = (states or {}).get(lang, "TRANSLATED")
            key["translations"][lang] = {
                "id": self._id(),
                "text": text,
                "state": state,
                "outdated": False,
            }
        self.keys.append(key)
        return key

    def text(self, name, lang, namespace=""):
        key = self.key(name, namespace)
        return key and key["translations"].get(lang, {}).get("text")

    def writes(self):
        return [
            entry for entry in self.log if entry[0] != "GET" and not entry[1].endswith("/export")
        ]

    def _id(self):
        self.next_id += 1
        return self.next_id

    # --- transport ---------------------------------------------------------------------

    def __call__(self, method, url, headers, body, timeout):
        parsed = urllib.parse.urlparse(url)
        path = parsed.path
        query = urllib.parse.parse_qs(parsed.query)
        self.log.append((method, path))
        if self.failures:
            failure = self.failures.pop(0)
            if isinstance(failure, BaseException):
                raise failure
            return failure
        if headers.get("X-API-Key") != API_KEY:
            return self._json(401, {"code": "invalid_project_api_key"})
        prefix = f"/v2/projects/{self.project_id}"
        if not path.startswith(prefix):
            return self._json(404, {"code": "resource_not_found"})
        route = path[len(prefix) :]
        data = json.loads(body) if body else None
        if method == "GET" and route == "":
            return self._json(
                200, {"id": self.project_id, "name": "test", "useNamespaces": self.use_namespaces}
            )
        if method == "GET" and route == "/languages":
            return self._json(
                200, {"_embedded": {"languages": self.languages}, "page": {"totalPages": 1}}
            )
        if method == "GET" and route == "/per-language-auto-translation-settings":
            return self._json(200, self.auto_translation)
        if method == "GET" and route == "/translations":
            return self._translations(query)
        if method == "POST" and route == "/keys":
            return self._create(data)
        if method == "PUT" and route == "/translations":
            return self._set(data)
        if method == "PUT" and route.startswith("/translations/") and "/set-state/" in route:
            tid, state = route.split("/")[2], route.split("/")[-1]
            for key in self.keys:
                for t in key["translations"].values():
                    if str(t["id"]) == tid:
                        t["state"] = state
                        return self._json(200, {})
            return self._json(404, {"code": "translation_not_found"})
        if method == "POST" and route == "/export":
            return self._export(data)
        return self._json(404, {"code": "not_found"})

    @staticmethod
    def _json(status, data, headers=None):
        return Response(
            status, headers or {"content-type": "application/json"}, json.dumps(data).encode()
        )

    def _view(self, key, langs):
        return {
            "keyId": key["id"],
            "keyName": key["name"],
            "keyNamespace": key["namespace"] or None,
            "keyIsPlural": key["isPlural"],
            "keyPluralArgName": key["pluralArgName"],
            "translations": {
                lang: dict(t) for lang, t in key["translations"].items() if lang in langs
            },
        }

    def _translations(self, query):
        size = int(query.get("size", ["20"])[0])
        self.page_size_seen.append(size)
        langs = query.get("languages", [])
        after = int(query.get("cursor", ["0"])[0])
        ordered = sorted(self.keys, key=lambda k: k["id"])
        page = [k for k in ordered if k["id"] > after][:size]
        more = len([k for k in ordered if k["id"] > after]) > size
        data = {
            "_embedded": {"keys": [self._view(k, langs) for k in page]},
            "nextCursor": str(page[-1]["id"]) if page and more else None,
        }
        if not page:
            data = {"nextCursor": None}
        return self._json(200, data)

    def _create(self, data):
        namespace = data.get("namespace") or ""
        if self.key(data["name"], namespace):
            return self._json(400, {"code": "key_exists"})
        key = self.add_key(
            data["name"],
            data.get("translations") or {},
            namespace,
            data.get("isPlural", False),
            data.get("states"),
        )
        key["pluralArgName"] = data.get("pluralArgName") or key["pluralArgName"]
        return self._json(201, {"id": key["id"], "name": key["name"]})

    def _set(self, data):
        key = self.key(data["key"], data.get("namespace") or "")
        if key is None:
            return self._json(404, {"code": "key_not_found"})
        base = next(lang["tag"] for lang in self.languages if lang["base"])
        for lang, text in data["translations"].items():
            current = key["translations"].get(lang)
            changed = current is not None and current["text"] != text
            if current is None:
                key["translations"][lang] = {
                    "id": self._id(),
                    "text": text,
                    "state": "TRANSLATED",
                    "outdated": False,
                }
            elif changed:
                current.update(text=text, state="TRANSLATED", outdated=False)
            if lang == base and changed:
                for other, t in key["translations"].items():
                    if other != base and t["text"]:
                        t["outdated"] = True
                        if t["state"] == "REVIEWED":
                            t["state"] = "TRANSLATED"
        return self._json(
            200,
            {
                "keyId": key["id"],
                "translations": {lang: key["translations"][lang] for lang in data["translations"]},
            },
        )

    def _export(self, data):
        langs = data.get("languages") or [lang["tag"] for lang in self.languages]
        states = data.get("filterState") or ["TRANSLATED", "REVIEWED"]
        namespaces = data.get("filterNamespace")
        files = {}
        for lang in langs:
            content = {}
            for key in self.keys:
                if namespaces is not None and key["namespace"] not in namespaces:
                    continue
                t = key["translations"].get(lang)
                if t and t["text"] and t["state"] in states:
                    content[key["name"]] = t["text"]
            if content:
                files[f"{lang}.json"] = content
        if not files:
            return self._json(400, {"code": "no_exported_result"})
        return Response(
            200,
            {"content-type": "application/zip"},
            make_zip({n: json.dumps(c, ensure_ascii=False) for n, c in files.items()}),
        )


def make_zip(files: dict[str, str | bytes]) -> bytes:
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, content in files.items():
            archive.writestr(name, content)
    return buffer.getvalue()


# --- a small repository ------------------------------------------------------------------

WEB_KEYS = ["Settings", "Hello {{name}}", "{{count}} cards", "Price: low to high"]
WEB = {
    "en": {"{{count}} cards_one": "{{count}} card", "{{count}} cards_other": "{{count}} cards"},
    "fr": {
        "Settings": "Paramètres",
        "Hello {{name}}": "Bonjour {{name}}",
        "{{count}} cards_one": "{{count}} carte",
        "{{count}} cards_other": "{{count}} cartes",
        "Price: low to high": "Prix croissant",
    },
    "de": {
        "Settings": "Einstellungen",
        "Hello {{name}}": "Hallo {{name}}",
        "{{count}} cards_one": "{{count}} Karte",
        "{{count}} cards_other": "{{count}} Karten",
    },
    "es": {},
}
MAINTENANCE = {
    "en": {"title": "Maintenance in progress", "retry": "Try again"},
    "fr": {"title": "Maintenance en cours", "retry": "Réessayer"},
    "de": {"title": "Wartung läuft"},
    "es": {"title": "Mantenimiento en curso", "retry": "Reintentar"},
}
ANDROID_EN = """<?xml version="1.0" encoding="utf-8"?>
<!-- English (default). -->
<resources>
    <!-- Tabs -->
    <string name="tab_scan">Scan</string>
    <string name="sign_in_with">Sign in with %1$s</string>
    <string name="app_version" translatable="false">Zukan</string>
    <string name="printing_language">Printing\\'s</string>
    <plurals name="card_in_deck">
        <item quantity="one">%2$s: %1$d set aside</item>
        <item quantity="other">%2$s: %1$d set aside</item>
    </plurals>
</resources>
"""
ANDROID_FR = """<?xml version="1.0" encoding="utf-8"?>
<resources xmlns:tools="http://schemas.android.com/tools">
    <!-- Onglets -->
    <string name="tab_scan">Scanner</string>
    <string name="sign_in_with">Se connecter avec %1$s</string>
    <plurals name="card_in_deck" tools:ignore="ImpliedQuantity">
        <item quantity="one">%2$s : %1$d mise de côté</item>
        <item quantity="other">%2$s : %1$d mises de côté</item>
    </plurals>
</resources>
"""
ANDROID_PARITY = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="nav_overview">Overview</string>
    <string name="nav_finance">Finance</string>
</resources>
"""

SERVER_TOML = """
title = "Server"
base_language = "en"
languages = ["fr", "de", "es"]
project_id_env = "TEST_SERVER_PROJECT_ID"
api_key_env = "TEST_SERVER_API_KEY"

[[resources]]
kind = "i18next"
namespace = ""
path = "web/locales/{lang}.json"
keys_file = "web/keys.json"

[[resources]]
kind = "flat-json"
namespace = "maintenance"
path = "backend/maintenance/{lang}.json"
"""
APP_TOML = """
title = "App"
base_language = "en"
languages = ["fr", "de", "es"]
project_id_env = "TEST_APP_PROJECT_ID"
api_key_env = "TEST_APP_API_KEY"

[[resources]]
kind = "android"
res_dir = "res"
"""


def dump(data) -> str:
    return json.dumps(data, indent=2, ensure_ascii=False) + "\n"


class RepoTestCase(unittest.TestCase):
    """A fresh repository and two fake Tolgee projects per test."""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="zukan-translations-"))
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.root = self.tmp / "repo"
        self.configs = self.tmp / "config"
        self.configs.mkdir()
        (self.configs / "server.toml").write_text(SERVER_TOML)
        (self.configs / "app.toml").write_text(APP_TOML)
        self.write("web/keys.json", json.dumps(WEB_KEYS))
        for lang, data in WEB.items():
            self.write(f"web/locales/{lang}.json", dump(data))
        for lang, data in MAINTENANCE.items():
            self.write(f"backend/maintenance/{lang}.json", dump(data))
        self.write("res/values/strings.xml", ANDROID_EN)
        self.write("res/values/strings_parity.xml", ANDROID_PARITY)
        self.write(
            "res/values/colors.xml",
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="x">#fff</color>\n</resources>\n',
        )
        self.write("res/values-fr/strings.xml", ANDROID_FR)
        self.server = FakeTolgee(37115)
        self.app = FakeTolgee(37116, namespaces=False)
        self.env = {
            "TOLGEE_API_URL": "https://tolgee.test",
            "TEST_SERVER_PROJECT_ID": "37115",
            "TEST_SERVER_API_KEY": API_KEY,
            "TEST_APP_PROJECT_ID": "37116",
            "TEST_APP_API_KEY": API_KEY,
        }
        os.environ.pop("GITHUB_ACTIONS", None)
        import client

        self._sleep = client.time.sleep
        client.time.sleep = lambda _s: None
        self.addCleanup(setattr, client.time, "sleep", self._sleep)

    def write(self, path: str, content: str) -> None:
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(
            textwrap.dedent(content) if content.startswith("\n") else content, encoding="utf-8"
        )

    def read(self, path: str) -> str:
        return (self.root / path).read_text(encoding="utf-8")

    def json(self, path: str) -> dict:
        return json.loads(self.read(path))

    def transport(self, method, url, headers, body, timeout):
        fake = self.server if "/projects/37115" in url else self.app
        return fake(method, url, headers, body, timeout)

    def cli(self, *args: str, env: dict | None = None) -> tuple[int, str]:
        """Run sync.py in-process; returns (exit code, output)."""
        saved = dict(os.environ)
        os.environ.update(self.env if env is None else env)
        for name in (
            "TEST_SERVER_API_KEY",
            "TEST_APP_API_KEY",
            "TEST_SERVER_PROJECT_ID",
            "TEST_APP_PROJECT_ID",
        ):
            if env is not None and name not in env:
                os.environ.pop(name, None)
        out = io.StringIO()
        try:
            with redirect_stdout(out), redirect_stderr(out):
                code = sync.main(
                    [*args, "--root", str(self.root), "--config-dir", str(self.configs)],
                    transport=self.transport,
                )
        finally:
            os.environ.clear()
            os.environ.update(saved)
        return code, out.getvalue()
