"""ICU MessageFormat, as Tolgee stores translations, and the conversions to and from the
formats of Zukan: i18next (web, maintenance page) and Android string resources.

Only what Zukan needs is supported: plain text, simple arguments `{name}`, and a whole
message that is one plural `{count, plural, one {…} other {…}}` with `#` for the count.
Apostrophes follow ICU (`'{'` is a literal brace, `''` a literal apostrophe; any other
apostrophe is literal, so "l'image" needs no escaping).
"""

from __future__ import annotations

import re
from dataclasses import dataclass

CATEGORIES = ("zero", "one", "two", "few", "many", "other")

# CLDR cardinal plural categories of the languages Zukan has or may get. Unknown
# languages accept every category.
CLDR = {
    "en": ("one", "other"),
    "fr": ("one", "many", "other"),
    "de": ("one", "other"),
    "es": ("one", "many", "other"),
    "it": ("one", "many", "other"),
    "pt": ("one", "many", "other"),
    "nl": ("one", "other"),
    "sv": ("one", "other"),
    "da": ("one", "other"),
    "nb": ("one", "other"),
    "fi": ("one", "other"),
    "el": ("one", "other"),
    "hu": ("one", "other"),
    "tr": ("one", "other"),
    "pl": ("one", "few", "many", "other"),
    "cs": ("one", "few", "many", "other"),
    "sk": ("one", "few", "many", "other"),
    "ru": ("one", "few", "many", "other"),
    "uk": ("one", "few", "many", "other"),
    "ar": ("zero", "one", "two", "few", "many", "other"),
    "ja": ("other",),
    "ko": ("other",),
    "zh": ("other",),
    "th": ("other",),
    "vi": ("other",),
    "id": ("other",),
}


def categories(lang: str) -> tuple[str, ...]:
    return CLDR.get(lang.split("-")[0].lower(), CATEGORIES)


class FormatError(ValueError):
    """A text that cannot be converted (unsupported syntax, unknown placeholder…)."""


# --- ICU syntax tree -------------------------------------------------------------------


@dataclass(frozen=True)
class Arg:
    name: str


@dataclass(frozen=True)
class Hash:
    pass


@dataclass(frozen=True)
class Plural:
    name: str
    forms: tuple[tuple[str, tuple], ...]  # (selector, nodes)


def parse(text: str) -> tuple:
    """Parse an ICU message into a tuple of str / Arg / Hash / Plural nodes."""
    nodes, pos = _parse(text, 0, in_plural=False, nested=False)
    if pos != len(text):
        raise FormatError(f"unexpected '}}' at {pos} in {text!r}")
    return nodes


def _parse(text: str, pos: int, in_plural: bool, nested: bool) -> tuple[tuple, int]:
    nodes: list = []
    buf: list[str] = []

    def flush():
        if buf:
            nodes.append("".join(buf))
            buf.clear()

    specials = "{}#|" if in_plural else "{}|"
    while pos < len(text):
        char = text[pos]
        if char == "'":
            nxt = text[pos + 1] if pos + 1 < len(text) else ""
            if nxt == "'":
                buf.append("'")
                pos += 2
            elif nxt and nxt in specials:
                pos += 1
                while True:
                    if pos >= len(text):
                        raise FormatError(f"unterminated quote in {text!r}")
                    if text[pos] == "'":
                        if text[pos + 1 : pos + 2] == "'":
                            buf.append("'")
                            pos += 2
                            continue
                        pos += 1
                        break
                    buf.append(text[pos])
                    pos += 1
            else:
                buf.append("'")
                pos += 1
        elif char == "{":
            flush()
            node, pos = _parse_argument(text, pos + 1)
            nodes.append(node)
        elif char == "}":
            if not nested:
                raise FormatError(f"unexpected '}}' in {text!r}")
            break
        elif char == "#" and in_plural:
            flush()
            nodes.append(Hash())
            pos += 1
        else:
            buf.append(char)
            pos += 1
    flush()
    return tuple(nodes), pos


_NAME = re.compile(r"\s*([^\s,{}]+)\s*")
_SELECTOR = re.compile(r"\s*(=\d+|[A-Za-z]+)\s*")


def _parse_argument(text: str, pos: int) -> tuple[object, int]:
    match = _NAME.match(text, pos)
    if not match:
        raise FormatError(f"empty argument in {text!r}")
    name, pos = match.group(1), match.end()
    if text[pos : pos + 1] == "}":
        return Arg(name), pos + 1
    if text[pos : pos + 1] != ",":
        raise FormatError(f"bad argument {name!r} in {text!r}")
    match = re.compile(r"\s*(\w+)\s*").match(text, pos + 1)
    if not match:
        raise FormatError(f"bad argument type in {text!r}")
    kind, pos = match.group(1), match.end()
    if kind != "plural":
        # number, date… : kept as a plain argument (Zukan's texts format values in code).
        depth = 0
        while pos < len(text):
            if text[pos] == "{":
                depth += 1
            elif text[pos] == "}":
                if depth == 0:
                    return Arg(name), pos + 1
                depth -= 1
            pos += 1
        raise FormatError(f"unterminated argument in {text!r}")
    if text[pos : pos + 1] != ",":
        raise FormatError(f"plural without forms in {text!r}")
    pos += 1
    offset = re.compile(r"\s*offset:\s*\d+").match(text, pos)
    if offset:
        raise FormatError(f"plural offsets are not supported: {text!r}")
    forms: list[tuple[str, tuple]] = []
    while True:
        while pos < len(text) and text[pos].isspace():
            pos += 1
        if text[pos : pos + 1] == "}":
            pos += 1
            break
        match = _SELECTOR.match(text, pos)
        if not match or text[match.end() : match.end() + 1] != "{":
            raise FormatError(f"bad plural form in {text!r}")
        selector = match.group(1)
        nodes, pos = _parse(text, match.end() + 1, in_plural=True, nested=True)
        if text[pos : pos + 1] != "}":
            raise FormatError(f"unterminated plural form in {text!r}")
        pos += 1
        if any(s == selector for s, _ in forms):
            raise FormatError(f"plural form {selector!r} twice in {text!r}")
        forms.append((selector, nodes))
    if not forms:
        raise FormatError(f"plural without forms in {text!r}")
    return Plural(name, tuple(forms)), pos


def _escape_text(text: str, in_plural: bool) -> str:
    specials = "{}#|'" if in_plural else "{}|'"
    out = []
    for index, char in enumerate(text):
        if char == "'":
            nxt = text[index + 1] if index + 1 < len(text) else None
            # An apostrophe before a special character, or before a placeholder that
            # follows this text, would start a quotation: double it.
            out.append("''" if nxt is None or nxt in specials else "'")
        elif char in "{}" or (char == "#" and in_plural):
            out.append(f"'{char}'")
        else:
            out.append(char)
    return "".join(out)


def serialize(nodes: tuple, in_plural: bool = False) -> str:
    out = []
    for node in nodes:
        if isinstance(node, str):
            out.append(_escape_text(node, in_plural))
        elif isinstance(node, Arg):
            out.append("{" + node.name + "}")
        elif isinstance(node, Hash):
            out.append("#")
        else:
            forms = " ".join(f"{sel} {{{serialize(sub, True)}}}" for sel, sub in node.forms)
            out.append(f"{{{node.name}, plural, {forms}}}")
    return "".join(out)


def same(a: str, b: str) -> bool:
    """Two ICU texts mean the same (Tolgee may reformat spaces or quoting)."""
    try:
        return _normalize(parse(a)) == _normalize(parse(b))
    except FormatError:
        return a == b


def _normalize(nodes: tuple) -> tuple:
    out: list = []
    for node in nodes:
        if isinstance(node, str):
            if out and isinstance(out[-1], str):
                out[-1] += node
            else:
                out.append(node)
        elif isinstance(node, Plural):
            out.append(Plural(node.name, tuple(sorted((s, _normalize(n)) for s, n in node.forms))))
        else:
            out.append(node)
    return tuple(out)


def split_plural(nodes: tuple) -> Plural | None:
    """The plural of a message that is one plural (spaces around it allowed)."""
    plurals = [n for n in nodes if isinstance(n, Plural)]
    others = [n for n in nodes if not isinstance(n, Plural)]
    if len(plurals) == 1 and all(isinstance(n, str) and not n.strip() for n in others):
        return plurals[0]
    return None


def check_forms(plural: Plural, lang: str) -> dict[str, tuple]:
    forms = {}
    for selector, nodes in plural.forms:
        if selector not in CATEGORIES:
            raise FormatError(
                f"plural form {selector!r} is not supported (use {', '.join(categories(lang))})"
            )
        forms[selector] = nodes
    if "other" not in forms:
        raise FormatError("plural without an 'other' form")
    return forms


# --- i18next ---------------------------------------------------------------------------

_I18N_VAR = re.compile(r"\{\{\s*([^{}\s,]+)\s*(?:,[^{}]*)?\}\}")


def i18next_vars(text: str) -> set[str]:
    return set(_I18N_VAR.findall(text))


def _i18next_nodes(text: str, count: str | None) -> tuple:
    if "$t(" in text:
        raise FormatError(f"nested translations ($t) are not supported: {text!r}")
    nodes: list = []
    pos = 0
    for match in _I18N_VAR.finditer(text):
        if match.start() > pos:
            nodes.append(text[pos : match.start()])
        name = match.group(1)
        nodes.append(Hash() if name == count else Arg(name))
        pos = match.end()
    if pos < len(text):
        nodes.append(text[pos:])
    return tuple(nodes)


def i18next_to_icu(value: str | dict[str, str], plural_arg: str = "count") -> str:
    """An i18next text, or the forms of a plural ({"one": …, "other": …}), as ICU."""
    if isinstance(value, str):
        return serialize(_i18next_nodes(value, None))
    ordered = sorted(value.items(), key=lambda kv: CATEGORIES.index(kv[0]))
    forms = tuple((cat, _i18next_nodes(text, plural_arg)) for cat, text in ordered)
    return serialize((Plural(plural_arg, forms),))


def _i18next_text(nodes: tuple, count: str | None) -> str:
    out = []
    for node in nodes:
        if isinstance(node, str):
            out.append(node)
        elif isinstance(node, Arg):
            out.append("{{" + node.name + "}}")
        elif isinstance(node, Hash):
            if count is None:
                raise FormatError("'#' outside a plural")
            out.append("{{" + count + "}}")
        else:
            raise FormatError("a plural inside a text that is not a plural")
    return "".join(out)


def icu_to_i18next(
    text: str, plural: bool, lang: str, plural_arg: str = "count"
) -> str | dict[str, str]:
    nodes = parse(text)
    if not plural:
        return _i18next_text(nodes, None)
    found = split_plural(nodes)
    if found is None:
        raise FormatError(f"expected one plural: {text!r}")
    return {cat: _i18next_text(sub, plural_arg) for cat, sub in check_forms(found, lang).items()}


# --- Android ---------------------------------------------------------------------------

ANDROID_TOKEN = re.compile(r"%(?:(\d+)\$)?([-#+ 0,(]*\d*(?:\.\d+)?)([a-zA-Z%])")


def android_tokens(text: str) -> dict[int, str]:
    """Format arguments of an Android text: {1: "%1$s", 2: "%2$d"} (index from 1)."""
    tokens: dict[int, str] = {}
    sequential = 0
    for match in ANDROID_TOKEN.finditer(text):
        conversion = match.group(3)
        if conversion in "%n":
            continue
        if match.group(1):
            index = int(match.group(1))
        else:
            sequential += 1
            index = sequential
        tokens.setdefault(index, match.group(0))
    return tokens


def token_type(token: str) -> str:
    return token[-1].lower()


@dataclass(frozen=True)
class AndroidInfo:
    """What the English text says about formatting: argument tokens by index, the index
    of the plural count (first integer argument of a plural), whether % is formatting."""

    tokens: dict[int, str]
    plural_index: int | None
    formatted: bool


def android_info(english: str | dict[str, str], formatted: bool = True) -> AndroidInfo:
    texts = [english] if isinstance(english, str) else list(english.values())
    tokens: dict[int, str] = {}
    if formatted:
        for text in texts:
            for index, token in android_tokens(text).items():
                tokens.setdefault(index, token)
    plural_index = None
    if not isinstance(english, str):
        integers = sorted(i for i, t in tokens.items() if token_type(t) == "d")
        plural_index = integers[0] if integers else None
    uses_percent = any("%%" in t for t in texts)
    return AndroidInfo(tokens, plural_index, formatted and (bool(tokens) or uses_percent))


def android_plural_arg(info: AndroidInfo) -> str:
    return str(info.plural_index - 1) if info.plural_index else "count"


def _android_nodes(text: str, info: AndroidInfo, in_plural: bool) -> tuple:
    if not info.formatted:
        return (text,) if text else ()
    nodes: list = []
    pos = 0
    sequential = 0
    for match in ANDROID_TOKEN.finditer(text):
        if match.start() > pos:
            nodes.append(text[pos : match.start()])
        conversion = match.group(3)
        if conversion == "%":
            nodes.append("%")
        elif conversion == "n":
            nodes.append("\n")
        else:
            if match.group(1):
                index = int(match.group(1))
            else:
                sequential += 1
                index = sequential
            nodes.append(
                Hash() if in_plural and index == info.plural_index else Arg(str(index - 1))
            )
        pos = match.end()
    if pos < len(text):
        nodes.append(text[pos:])
    return tuple(nodes)


def android_to_icu(value: str | dict[str, str], info: AndroidInfo) -> str:
    """An Android text (unescaped), or plural quantities, as ICU."""
    if isinstance(value, str):
        return serialize(_android_nodes(value, info, False))
    ordered = sorted(value.items(), key=lambda kv: CATEGORIES.index(kv[0]))
    forms = tuple((cat, _android_nodes(text, info, True)) for cat, text in ordered)
    return serialize((Plural(android_plural_arg(info), forms),))


def _android_text(nodes: tuple, info: AndroidInfo, in_plural: bool) -> str:
    out = []
    for node in nodes:
        if isinstance(node, str):
            out.append(node.replace("%", "%%") if info.formatted else node)
        elif isinstance(node, Arg):
            if not node.name.isdigit() or int(node.name) + 1 not in info.tokens:
                raise FormatError(f"unknown placeholder {{{node.name}}}")
            out.append(info.tokens[int(node.name) + 1])
        elif isinstance(node, Hash):
            if not in_plural or info.plural_index is None:
                raise FormatError("'#' where the English text has no count")
            out.append(info.tokens[info.plural_index])
        else:
            raise FormatError("a plural inside a text that is not a plural")
    return "".join(out)


def icu_to_android(text: str, plural: bool, lang: str, info: AndroidInfo) -> str | dict[str, str]:
    nodes = parse(text)
    if not plural:
        return _android_text(nodes, info, False)
    found = split_plural(nodes)
    if found is None:
        raise FormatError(f"expected one plural: {text!r}")
    return {cat: _android_text(sub, info, True) for cat, sub in check_forms(found, lang).items()}
