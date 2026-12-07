"""Full page shown instead of the web interface while the server is in maintenance.

Self-contained (styles, logo and texts inline): nothing else is loaded, so the web
interface is really cut. Written in the user's language (saved on the account, else the
browser's); the page itself switches to the language last used in the browser when the
visitor is unknown, and reloads once the data sync is over.
"""

import base64
import json
from functools import cache
from html import escape
from importlib.resources import files
from string import Template

LANGUAGES = ("en", "fr", "de", "es")


def _load_texts() -> dict[str, dict[str, str]]:
    """Texts of each language from `app/locales/maintenance/<lang>.json` (translated on
    Tolgee, see scripts/translations). A text missing from a language is shown in English."""
    folder = files("app") / "locales" / "maintenance"
    english = json.loads((folder / "en.json").read_text(encoding="utf-8"))
    texts = {}
    for lang in LANGUAGES:
        own = json.loads((folder / f"{lang}.json").read_text(encoding="utf-8"))
        texts[lang] = {key: own.get(key) or text for key, text in english.items()}
    return texts


TEXTS: dict[str, dict[str, str]] = _load_texts()


@cache
def _template() -> Template:
    static = files("app") / "static"
    logo = base64.b64encode((static / "logo-dark.webp").read_bytes()).decode()
    page = (static / "maintenance.html").read_text(encoding="utf-8")
    # Logo and texts never change: filled once.
    texts = json.dumps(TEXTS, ensure_ascii=False).replace("</", "<\\/")
    page = Template(page).safe_substitute(logo=f"data:image/webp;base64,{logo}", texts=texts)
    return Template(page)


def accept_language(header: str | None) -> str | None:
    """First supported language of an Accept-Language header, by preference."""
    ranked: list[tuple[float, int, str]] = []
    for index, part in enumerate((header or "").split(",")):
        tag, _, params = part.strip().partition(";")
        quality = 1.0
        if params.strip().startswith("q="):
            try:
                quality = float(params.strip()[2:])
            except ValueError:
                continue
        lang = tag.strip().split("-")[0].lower()
        if lang in LANGUAGES and quality > 0:
            ranked.append((-quality, index, lang))
    return min(ranked)[2] if ranked else None


def render(lang: str | None, known: bool) -> str:
    """The page in `lang` (English if unsupported). `known`: the language is the signed-in
    user's, so the browser's stored one does not replace it."""
    lang = lang if lang in LANGUAGES else "en"
    return _template().substitute(
        lang=lang,
        known="1" if known else "0",
        **{key: escape(value) for key, value in TEXTS[lang].items()},
    )
