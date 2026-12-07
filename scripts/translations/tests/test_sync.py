"""Bootstrap, push and pull end to end against mocked Tolgee projects."""

import json
import shutil
import subprocess
import unittest
from pathlib import Path

from support import RepoTestCase, dump

import config
from client import Response

REPO = Path(__file__).resolve().parents[3]


class BootstrapTest(RepoTestCase):
    def test_dry_run_changes_nothing(self):
        code, out = self.cli("bootstrap", "--project", "all")
        self.assertEqual(code, 0, out)
        self.assertIn("dry run: nothing was changed", out)
        self.assertEqual(self.server.writes(), [])
        self.assertEqual(self.app.writes(), [])
        self.assertIn("6 keys to create", out)

    def test_initial_import(self):
        code, out = self.cli("bootstrap", "--project", "all", "--apply")
        self.assertEqual(code, 0, out)
        cards = self.server.key("{{count}} cards")
        self.assertTrue(cards["isPlural"])
        self.assertEqual(
            cards["translations"]["en"]["text"], "{count, plural, one {# card} other {# cards}}"
        )
        self.assertEqual(cards["translations"]["fr"]["state"], "REVIEWED")
        self.assertEqual(self.server.text("Hello {{name}}", "de"), "Hallo {name}")
        self.assertEqual(self.server.text("Settings", "en"), "Settings")
        self.assertEqual(self.server.text("retry", "fr", "maintenance"), "Réessayer")
        self.assertIsNone(self.server.text("retry", "de", "maintenance"))
        self.assertEqual(self.app.text("printing_language", "en"), "Printing's")
        self.assertIsNone(self.app.key("app_version"))  # translatable="false"
        deck = self.app.key("card_in_deck")
        self.assertEqual(deck["pluralArgName"], "0")
        self.assertEqual(
            deck["translations"]["fr"]["text"],
            "{0, plural, one {{1} : # mise de côté} other {{1} : # mises de côté}}",
        )

    def test_existing_remote_translations_are_never_overwritten(self):
        self.server.add_key("Settings", {"en": "Settings", "fr": "Réglages"})
        self.server.add_key("Hello {{name}}", {"en": "Hello {name}"})
        code, out = self.cli("bootstrap", "--project", "server", "--apply")
        self.assertEqual(code, 0, out)
        self.assertIn("fr Settings", out)  # reported conflict
        self.assertEqual(self.server.text("Settings", "fr"), "Réglages")
        self.assertEqual(self.server.text("Settings", "de"), "Einstellungen")  # empty slot filled
        hello = self.server.key("Hello {{name}}")
        self.assertEqual(hello["translations"]["fr"]["state"], "REVIEWED")

    def test_second_run_does_nothing(self):
        self.cli("bootstrap", "--project", "all", "--apply")
        before = len(self.server.writes()) + len(self.app.writes())
        code, out = self.cli("bootstrap", "--project", "all", "--apply")
        self.assertEqual(code, 0, out)
        self.assertEqual(len(self.server.writes()) + len(self.app.writes()), before)
        self.assertIn("0 keys to create, 0 empty translations to fill", out)

    def test_missing_language_on_tolgee(self):
        self.app.languages = [lang for lang in self.app.languages if lang["tag"] != "es"]
        code, out = self.cli("bootstrap", "--project", "app", "--apply")
        self.assertEqual(code, 2)
        self.assertIn("languages missing on Tolgee: es", out)
        self.assertEqual(self.app.writes(), [])


class PushTest(RepoTestCase):
    def setUp(self):
        super().setUp()
        self.cli("bootstrap", "--project", "all", "--apply")
        self.server.log.clear()
        self.app.log.clear()

    def test_new_keys_and_changed_english(self):
        self.write(
            "web/keys.json",
            json.dumps(
                ["Settings", "Hello {{name}}", "{{count}} cards", "Price: low to high", "New page"]
            ),
        )
        self.write(
            "web/locales/en.json",
            dump(
                {
                    "{{count}} cards_one": "{{count}} card",
                    "{{count}} cards_other": "{{count}} cards total",
                }
            ),
        )
        code, out = self.cli("push", "--project", "server")
        self.assertEqual(code, 0, out)
        self.assertEqual(self.server.text("New page", "en"), "New page")
        cards = self.server.key("{{count}} cards")
        self.assertEqual(
            cards["translations"]["en"]["text"],
            "{count, plural, one {# card} other {# cards total}}",
        )
        # The French translation stays, marked outdated and back to review.
        self.assertEqual(
            cards["translations"]["fr"]["text"], "{count, plural, one {# carte} other {# cartes}}"
        )
        self.assertTrue(cards["translations"]["fr"]["outdated"])
        self.assertEqual(cards["translations"]["fr"]["state"], "TRANSLATED")
        self.assertEqual(self.app.log, [])  # only the server project

    def test_never_touches_translations_or_deletes_keys(self):
        self.write("web/keys.json", json.dumps(["Settings"]))
        self.write("web/locales/en.json", "{}\n")
        self.write("web/locales/fr.json", dump({"Settings": "Changed in git"}))
        code, out = self.cli("push", "--project", "server")
        self.assertEqual(code, 0, out)
        self.assertEqual(self.server.text("Settings", "fr"), "Paramètres")
        self.assertIsNotNone(self.server.key("Hello {{name}}"))
        self.assertIn("Obsolete keys on Tolgee (not deleted)", out)
        self.assertEqual([w for w in self.server.writes() if w[0] != "GET"], [])

    def test_repeated_push_without_changes_writes_nothing(self):
        for _ in range(2):
            code, out = self.cli("push", "--project", "all")
            self.assertEqual(code, 0, out)
        self.assertEqual(self.server.writes() + self.app.writes(), [])

    def test_dry_run(self):
        self.write(
            "res/values/strings_parity.xml",
            self.read("res/values/strings_parity.xml").replace("Finance", "Money"),
        )
        code, out = self.cli("push", "--project", "app", "--dry-run")
        self.assertEqual(code, 0, out)
        self.assertIn("nav_finance", out)
        self.assertEqual(self.app.writes(), [])
        self.assertEqual(self.app.text("nav_finance", "en"), "Finance")

    def test_refuses_when_machine_translation_runs_automatically(self):
        self.server.auto_translation[0]["usingMachineTranslation"] = True
        self.write("web/keys.json", json.dumps(["Settings", "Brand new"]))
        code, out = self.cli("push", "--project", "server")
        self.assertEqual(code, 2)
        self.assertIn("machine translation", out)
        self.assertIsNone(self.server.key("Brand new"))

    def test_namespaces_must_be_enabled(self):
        self.server.use_namespaces = False
        code, out = self.cli("push", "--project", "server")
        self.assertEqual(code, 2)
        self.assertIn("enable namespaces", out)

    def test_one_project_failing_does_not_stop_the_other(self):
        self.server.failures = [Response(500, {}, b"")] * 10
        self.write(
            "res/values/strings_parity.xml",
            self.read("res/values/strings_parity.xml").replace("Finance", "Money"),
        )
        code, out = self.cli("push", "--project", "all")
        self.assertEqual(code, 4)
        self.assertEqual(self.app.text("nav_finance", "en"), "Money")


class PullTest(RepoTestCase):
    def setUp(self):
        super().setUp()
        self.cli("bootstrap", "--project", "all", "--apply")

    def review(self, fake, name, lang, text, state="REVIEWED", namespace=""):
        key = fake.key(name, namespace)
        key["translations"][lang] = {
            "id": fake._id(),
            "text": text,
            "state": state,
            "outdated": False,
        }

    def test_nothing_new_changes_nothing_but_records_the_lock(self):
        before = {p: self.read(p) for p in ("web/locales/fr.json", "res/values-fr/strings.xml")}
        code, out = self.cli("pull", "--project", "all")
        self.assertEqual(code, 0, out)
        for path, text in before.items():
            self.assertEqual(self.read(path), text)
        lock = json.loads(self.read("scripts/translations/state/server.lock.json"))
        self.assertIn("Settings", lock["translations"]["fr"][""])
        code, out = self.cli("pull", "--project", "all")
        self.assertIn("0 translations changed in 0 files", out)

    def test_only_reviewed_translations_are_pulled(self):
        self.review(self.server, "Settings", "es", "Ajustes")
        self.review(self.server, "Hello {{name}}", "es", "Hola {name}", state="TRANSLATED")
        self.review(self.server, "retry", "de", "Erneut versuchen", namespace="maintenance")
        self.review(self.app, "tab_scan", "es", "Escanear")
        self.review(
            self.app,
            "card_in_deck",
            "de",
            "{0, plural, one {{1}: # zurückgelegt} other {{1}: # zurückgelegt}}",
        )
        code, out = self.cli("pull", "--project", "all")
        self.assertEqual(code, 0, out)
        self.assertEqual(self.json("web/locales/es.json"), {"Settings": "Ajustes"})
        self.assertEqual(self.json("backend/maintenance/de.json")["retry"], "Erneut versuchen")
        es = self.read("res/values-es/strings.xml")
        self.assertIn('<string name="tab_scan">Escanear</string>', es)
        de = self.read("res/values-de/strings.xml")
        self.assertIn('<item quantity="one">%2$s: %1$d zurückgelegt</item>', de)
        # English files are never written.
        self.assertEqual(self.read("res/values/strings.xml"), __import__("support").ANDROID_EN)

    def test_community_correction_replaces_the_released_translation(self):
        self.cli("pull", "--project", "server")  # records the lock
        self.review(self.server, "Settings", "fr", "Réglages")
        self.review(
            self.server,
            "{{count}} cards",
            "fr",
            "{count, plural, one {# carte} many {# de cartes} other {# cartes}}",
        )
        code, out = self.cli("pull", "--project", "server")
        self.assertEqual(code, 0, out)
        fr = self.json("web/locales/fr.json")
        self.assertEqual(fr["Settings"], "Réglages")
        self.assertEqual(fr["{{count}} cards_many"], "{{count}} de cartes")
        self.assertEqual(list(fr)[:2], ["Settings", "Hello {{name}}"])  # order kept

    def test_conflict_keeps_the_repository_and_reports(self):
        self.cli("pull", "--project", "server")
        self.write(
            "web/locales/fr.json",
            self.read("web/locales/fr.json").replace("Paramètres", "Préférences"),
        )
        self.review(self.server, "Settings", "fr", "Réglages")
        code, out = self.cli("pull", "--project", "server")
        self.assertEqual(code, 0, out)
        self.assertIn("Conflicts (repository kept)", out)
        self.assertEqual(self.json("web/locales/fr.json")["Settings"], "Préférences")
        code, out = self.cli("pull", "--project", "server", "--accept-remote")
        self.assertEqual(self.json("web/locales/fr.json")["Settings"], "Réglages")

    def test_unknown_keys_and_bad_placeholders_are_refused(self):
        self.server.add_key(
            "Removed text", {"en": "Removed text", "fr": "Supprimé"}, states={"fr": "REVIEWED"}
        )
        self.review(self.server, "Hello {{name}}", "es", "Hola {nombre}")
        self.review(self.app, "sign_in_with", "es", "Entrar con {3}")
        code, out = self.cli("pull", "--project", "all")
        self.assertEqual(code, 0, out)
        self.assertIn("Unknown or obsolete keys skipped", out)
        self.assertIn("unknown placeholders ['nombre']", out)
        self.assertIn("unknown placeholder {3}", out)
        self.assertNotIn("Removed text", self.read("web/locales/fr.json"))
        self.assertNotIn("Hola", self.read("web/locales/es.json"))

    def test_empty_export(self):
        for key in self.app.keys:
            for t in key["translations"].values():
                t["state"] = "TRANSLATED"
        before = self.read("res/values-fr/strings.xml")
        code, out = self.cli("pull", "--project", "app")
        self.assertEqual(code, 0, out)
        self.assertEqual(self.read("res/values-fr/strings.xml"), before)

    def test_malformed_archive_writes_nothing(self):
        self.server.failures = [Response(200, {}, b"PK\x03\x04garbage")] * 2
        before = self.read("web/locales/fr.json")
        code, out = self.cli("pull", "--project", "server")
        self.assertEqual(code, 4)
        self.assertIn("refused export", out)
        self.assertEqual(self.read("web/locales/fr.json"), before)

    def test_dry_run_writes_nothing(self):
        self.review(self.server, "Settings", "es", "Ajustes")
        code, out = self.cli("pull", "--project", "server", "--dry-run")
        self.assertEqual(code, 0, out)
        self.assertIn("would change", out)
        self.assertEqual(self.json("web/locales/es.json"), {})


class RealRepositoryTest(unittest.TestCase):
    """The configuration of this repository (no Tolgee involved)."""

    def test_configs_load_and_validate(self):
        if not shutil.which("node"):
            self.skipTest("node is needed to list the web texts")
        import validate
        from workspace import Workspace

        for name in config.PROJECTS:
            project = config.load(name, REPO)
            report = validate.run(
                project, Workspace(REPO), report=__import__("report").Report(name, quiet=True)
            )
            self.assertEqual(report.errors, [], name)

    def test_web_keys_command(self):
        if not shutil.which("node"):
            self.skipTest("node is needed")
        done = subprocess.run(
            ["node", "web/scripts/check-i18n.mjs", "--keys"],
            cwd=REPO,
            capture_output=True,
            text=True,
            check=True,
        )
        keys = json.loads(done.stdout)
        self.assertIn("Settings", keys)
        self.assertEqual(keys, sorted(keys))


if __name__ == "__main__":
    unittest.main()
