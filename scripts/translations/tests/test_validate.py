"""Offline validation of translation files (what translations-check.yml runs)."""

import subprocess
import unittest

from support import RepoTestCase, dump


class ValidateTest(RepoTestCase):
    def validate(self, *extra):
        return self.cli("validate", "--project", "all", *extra)

    def test_valid_repository_passes_with_completeness_warnings(self):
        code, out = self.validate()
        self.assertEqual(code, 0, out)
        # es has no web translation and de lacks a maintenance text: warnings only.
        self.assertIn("not translated yet", out)

    def test_invalid_json(self):
        self.write("web/locales/fr.json", '{"Settings": "Paramètres",}')
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("invalid JSON", out)

    def test_duplicate_keys_and_bom(self):
        self.write("web/locales/de.json", '{"Settings": "A", "Settings": "B"}')
        (self.root / "backend/maintenance/fr.json").write_bytes(b"\xef\xbb\xbf{}")
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("duplicate key 'Settings'", out)
        self.assertIn("byte order mark", out)

    def test_unknown_key_and_empty_text(self):
        self.write("web/locales/de.json", dump({"Old text": "Alt", "Settings": ""}))
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("'Old text' is not an English text any more", out)
        self.assertIn("'Settings' is empty", out)

    def test_placeholder_mismatch(self):
        self.write("web/locales/de.json", dump({"Hello {{name}}": "Hallo {{nom}}"}))
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("unknown placeholders ['nom']", out)

    def test_plural_without_other(self):
        self.write("web/locales/de.json", dump({"{{count}} cards_one": "{{count}} Karte"}))
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("without the 'other' form", out)

    def test_english_plural_forms_required(self):
        self.write("web/locales/en.json", dump({"{{count}} cards_other": "{{count}} cards"}))
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("needs {{count}} cards_one", out)

    def test_android_errors(self):
        broken = support_fr().replace("Scanner", "L'scanner").replace("%1$s", "%1$d")
        broken = broken.replace(
            "</resources>",
            '    <string name="app_version">Zukan</string>\n    <string name="gone">x</string>\n</resources>',
        )
        self.write("res/values-fr/strings.xml", broken)
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("unescaped apostrophe", out)
        self.assertIn("%1$d where English has %1$s", out)
        self.assertIn('translatable="false"', out)
        self.assertIn("'gone' is not in values/", out)

    def test_android_malformed_xml(self):
        self.write("res/values-fr/strings.xml", support_fr().replace("</resources>", ""))
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("invalid XML", out)

    def test_android_duplicate_name(self):
        self.write(
            "res/values-fr/strings_parity.xml",
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="tab_scan">Scan</string>\n</resources>\n',
        )
        code, out = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("is also in", out)

    def test_deleted_translation_against_base_ref(self):
        git = ["git", "-C", str(self.root)]
        subprocess.run([*git, "init", "-q"], check=True)
        subprocess.run([*git, "add", "."], check=True)
        subprocess.run(
            [*git, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "base"], check=True
        )
        fr = self.json("web/locales/fr.json")
        del fr["Settings"]
        self.write("web/locales/fr.json", dump(fr))
        code, out = self.validate("--base-ref", "HEAD")
        self.assertEqual(code, 1)
        self.assertIn("translation of 'Settings' deleted", out)


def support_fr():
    import support

    return support.ANDROID_FR


if __name__ == "__main__":
    unittest.main()
