"""ICU conversions, Android escaping and file edits (no network)."""

import unittest

import support  # noqa: F401  (import path)

import android_xml
import icu


class IcuTest(unittest.TestCase):
    def test_i18next_plain_and_placeholders(self):
        self.assertEqual(icu.i18next_to_icu("Hello {{name}}"), "Hello {name}")
        self.assertEqual(icu.icu_to_i18next("Bonjour {name}", False, "fr"), "Bonjour {{name}}")

    def test_i18next_plural_round_trip(self):
        forms = {"one": "{{count}} card", "other": "{{count}} cards"}
        text = icu.i18next_to_icu(forms)
        self.assertEqual(text, "{count, plural, one {# card} other {# cards}}")
        self.assertEqual(icu.icu_to_i18next(text, True, "en"), forms)
        fr = icu.icu_to_i18next(
            "{count, plural, one {# carte} many {# de cartes} other {# cartes}}", True, "fr"
        )
        self.assertEqual(fr["many"], "{{count}} de cartes")

    def test_apostrophes_and_braces_survive(self):
        for text in [
            "l'image",
            "it's {{name}}'s",
            "a {literal} brace",
            "'quoted'",
            "end'",
            "50% #1",
        ]:
            with self.subTest(text=text):
                self.assertEqual(icu.icu_to_i18next(icu.i18next_to_icu(text), False, "fr"), text)
        forms = {"one": "# {{count}} l'un", "other": "{{count}}'s"}
        self.assertEqual(icu.icu_to_i18next(icu.i18next_to_icu(forms), True, "fr"), forms)

    def test_tolgee_reformatting_is_the_same_text(self):
        self.assertTrue(
            icu.same(
                "{count, plural, one {# card} other {# cards}}",
                "{count,plural,other {# cards} one {# card}}",
            )
        )
        self.assertFalse(
            icu.same(
                "{count, plural, one {# card} other {# cards}}",
                "{count, plural, one {# card} other {# decks}}",
            )
        )

    def test_plural_errors(self):
        with self.assertRaises(icu.FormatError):
            icu.icu_to_i18next("{count, plural, one {# card}}", True, "en")  # no other
        with self.assertRaises(icu.FormatError):
            icu.icu_to_i18next("{count, plural, =0 {none} other {#}}", True, "en")
        with self.assertRaises(icu.FormatError):
            icu.icu_to_i18next("Cards: {count, plural, one {#} other {#}}", True, "en")
        with self.assertRaises(icu.FormatError):
            icu.icu_to_i18next("{count, plural, one {#} other {#}}", False, "en")
        with self.assertRaises(icu.FormatError):
            icu.parse("{unclosed")

    def test_android_placeholders(self):
        info = icu.android_info("Sign in with %1$s")
        self.assertEqual(icu.android_to_icu("Sign in with %1$s", info), "Sign in with {0}")
        self.assertEqual(
            icu.icu_to_android("Se connecter avec {0}", False, "fr", info), "Se connecter avec %1$s"
        )
        with self.assertRaises(icu.FormatError):
            icu.icu_to_android("Avec {1}", False, "fr", info)

    def test_android_plural_uses_hash_for_the_count(self):
        english = {"one": "%2$s: %1$d set aside", "other": "%2$s: %1$d set aside"}
        info = icu.android_info(english)
        text = icu.android_to_icu(english, info)
        self.assertEqual(text, "{0, plural, one {{1}: # set aside} other {{1}: # set aside}}")
        fr = icu.icu_to_android(
            "{0, plural, one {{1} : # mise} many {{1} : # mises} other {{1} : # mises}}",
            True,
            "fr",
            info,
        )
        self.assertEqual(fr["many"], "%2$s : %1$d mises")

    def test_android_percent(self):
        info = icu.android_info("%1$d%% done")
        self.assertEqual(icu.android_to_icu("%1$d%% done", info), "{0}% done")
        self.assertEqual(icu.icu_to_android("{0} % fait", False, "fr", info), "%1$d %% fait")
        plain = icu.android_info("Done: 100%.")
        self.assertEqual(icu.icu_to_android("Fini : 100 %.", False, "fr", plain), "Fini : 100 %.")


class AndroidXmlTest(unittest.TestCase):
    def test_decode_and_encode(self):
        self.assertEqual(android_xml.decode('Printing\\\'s \\"x\\" &amp; y'), 'Printing\'s "x" & y')
        self.assertEqual(
            android_xml.encode('Printing\'s "x" & <y>'), 'Printing\\\'s \\"x\\" &amp; &lt;y>'
        )
        self.assertEqual(android_xml.encode("@home"), "\\@home")
        self.assertEqual(
            android_xml.decode(android_xml.encode("line\nnext\ttab \\ back")),
            "line\nnext\ttab \\ back",
        )

    def test_escaping_problems(self):
        self.assertTrue(android_xml.escaping_problems("Printing's"))
        self.assertTrue(android_xml.escaping_problems('say "hi"'))
        self.assertTrue(android_xml.escaping_problems("@oops text"))
        self.assertEqual(android_xml.escaping_problems("Printing\\'s"), [])
        self.assertEqual(android_xml.escaping_problems('"it\'s quoted"'), [])

    def test_replace_keeps_everything_else(self):
        text = support.ANDROID_FR
        elements = {e.name: e for e in android_xml.scan(text)}
        changed = android_xml.replace(text, elements["tab_scan"], "Numériser l'carte")
        self.assertIn('<string name="tab_scan">Numériser l\\\'carte</string>', changed)
        self.assertEqual(changed.replace("Numériser l\\'carte", "Scanner"), text)

    def test_replace_plural_with_new_quantity(self):
        text = support.ANDROID_FR
        element = {e.name: e for e in android_xml.scan(text)}["card_in_deck"]
        changed = android_xml.replace(
            text, element, {"one": "%2$s : %1$d", "many": "%2$s : %1$d m", "other": "%2$s : %1$d o"}
        )
        self.assertIn('<plurals name="card_in_deck" tools:ignore="ImpliedQuantity">', changed)
        self.assertIn('        <item quantity="many">%2$s : %1$d m</item>\n', changed)
        android_xml.check_xml(changed)

    def test_insert_after_predecessor(self):
        text = support.ANDROID_FR
        changed = android_xml.insert(text, "tab_scan", "new_key", "Nouveau")
        self.assertIn(
            '<string name="tab_scan">Scanner</string>\n    <string name="new_key">Nouveau</string>\n',
            changed,
        )
        first = android_xml.insert(android_xml.EMPTY, None, "a", "A")
        self.assertEqual(
            first,
            '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="a">A</string>\n</resources>\n',
        )


if __name__ == "__main__":
    unittest.main()
