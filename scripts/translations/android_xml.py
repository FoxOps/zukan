"""Android string resources (`res/values*/…xml`): a scanner that keeps the position of
every element, Android's escaping rules, and edits that change only the text of the
strings concerned (comments, order, attributes and formatting stay as they are)."""

from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from html import unescape

from icu import CATEGORIES

_COMMENT = re.compile(r"<!--.*?-->", re.S)
_ELEMENT = re.compile(r"<(string|plurals|string-array)\b([^>]*?)(?:/>|>(.*?)</\1\s*>)", re.S)
_ITEM = re.compile(r"<item\b([^>]*?)(?:/>|>(.*?)</item\s*>)", re.S)
_ATTR = re.compile(r"([\w:.-]+)\s*=\s*\"([^\"]*)\"")
_RESOURCES = re.compile(r"<resources\b[^>]*>")


@dataclass
class Item:
    quantity: str
    raw: str
    start: int  # of the raw text
    end: int


@dataclass
class Element:
    kind: str  # string, plurals, string-array
    name: str
    attrs: dict[str, str]
    raw: str  # inner text of a <string>
    start: int  # whole element
    end: int
    inner_start: int
    inner_end: int
    items: list[Item] = field(default_factory=list)

    @property
    def translatable(self) -> bool:
        return self.attrs.get("translatable", "true") != "false"

    @property
    def formatted(self) -> bool:
        return self.attrs.get("formatted", "true") != "false"

    @property
    def markup(self) -> bool:
        """Contains child elements (<b>, <xliff:g>…): not synchronized, kept as is."""
        raws = [self.raw] if self.kind == "string" else [i.raw for i in self.items]
        return any("<" in r for r in raws)


class AndroidXmlError(ValueError):
    pass


def check_xml(text: str) -> None:
    try:
        root = ET.fromstring(text.encode("utf-8"))
    except ET.ParseError as error:
        raise AndroidXmlError(f"invalid XML: {error}") from None
    if root.tag != "resources":
        raise AndroidXmlError("the root element is not <resources>")


def scan(text: str) -> list[Element]:
    """Elements of a resources file, in order (comments ignored)."""
    masked = _COMMENT.sub(lambda m: " " * len(m.group(0)), text)
    elements = []
    for match in _ELEMENT.finditer(masked):
        attrs = dict(_ATTR.findall(match.group(2)))
        inner = match.group(3) or ""
        inner_start = match.start(3) if match.group(3) is not None else match.end()
        element = Element(
            kind=match.group(1),
            name=attrs.get("name", ""),
            attrs=attrs,
            raw=text[inner_start : inner_start + len(inner)] if match.group(1) == "string" else "",
            start=match.start(),
            end=match.end(),
            inner_start=inner_start,
            inner_end=inner_start + len(inner),
        )
        if element.kind != "string":
            for item in _ITEM.finditer(inner):
                item_attrs = dict(_ATTR.findall(item.group(1)))
                raw = item.group(2) or ""
                start = inner_start + (item.start(2) if item.group(2) is not None else item.end())
                element.items.append(
                    Item(
                        item_attrs.get("quantity", ""),
                        text[start : start + len(raw)],
                        start,
                        start + len(raw),
                    )
                )
        elements.append(element)
    return elements


# --- escaping ----------------------------------------------------------------------------


def decode(raw: str) -> str:
    """The text Android shows for the raw XML content of a string (aapt2 rules: XML
    entities, backslash escapes, double quotes keep spaces, other spaces collapse)."""
    text = unescape(raw)
    out: list[str] = []
    quoted = False
    index = 0
    while index < len(text):
        char = text[index]
        if char == "\\" and index + 1 < len(text):
            nxt = text[index + 1]
            if nxt == "n":
                out.append("\n")
            elif nxt == "t":
                out.append("\t")
            elif nxt == "u" and re.fullmatch(r"[0-9a-fA-F]{4}", text[index + 2 : index + 6]):
                out.append(chr(int(text[index + 2 : index + 6], 16)))
                index += 4
            else:
                out.append(nxt)
            index += 2
            continue
        if char == '"':
            quoted = not quoted
        elif char.isspace() and not quoted:
            if not out or out[-1] != " ":
                out.append(" ")
        else:
            out.append(char)
        index += 1
    result = "".join(out)
    return result.strip(" ") if not raw.startswith('"') else result


def encode(text: str) -> str:
    """Raw XML content of a string showing `text` (the style of Zukan's files: \\' and \\")."""
    out = []
    for index, char in enumerate(text):
        if char == "\\":
            out.append("\\\\")
        elif char == "'":
            out.append("\\'")
        elif char == '"':
            out.append('\\"')
        elif char == "\n":
            out.append("\\n")
        elif char == "\t":
            out.append("\\t")
        elif char in "@?" and index == 0:
            out.append("\\" + char)
        elif char == "&":
            out.append("&amp;")
        elif char == "<":
            out.append("&lt;")
        else:
            out.append(char)
    result = "".join(out)
    # Leading, trailing or repeated spaces would be collapsed: keep them in quotes.
    if result != result.strip(" ") or "  " in result:
        result = f'"{result}"'
    return result


def escaping_problems(raw: str) -> list[str]:
    """Raw text that aapt2 would reject or silently change."""
    problems = []
    if raw.startswith('"') and raw.endswith('"') and len(raw) > 1:
        body = raw[1:-1]
    else:
        body = raw
    index = 0
    while index < len(body):
        char = body[index]
        if char == "\\":
            index += 2
            continue
        if char == "'" and body is raw:
            problems.append("unescaped apostrophe (write \\')")
        elif char == '"':
            problems.append('unescaped double quote (write \\")')
        index += 1
    stripped = raw.lstrip()
    if stripped[:1] in ("@", "?") and not re.fullmatch(r"[@?][\w.:+/-]+", stripped):
        problems.append("starts with @ or ? (write \\@ or \\?)")
    return sorted(set(problems))


def value(element: Element) -> str | dict[str, str]:
    if element.kind == "string":
        return decode(element.raw)
    return {item.quantity: decode(item.raw) for item in element.items}


# --- edits -------------------------------------------------------------------------------


def _indent_before(text: str, pos: int) -> str:
    line_start = text.rfind("\n", 0, pos) + 1
    prefix = text[line_start:pos]
    return prefix if not prefix.strip() else "    "


def _plural_items(forms: dict[str, str], indent: str, item_indent: str) -> str:
    ordered = sorted(forms.items(), key=lambda kv: CATEGORIES.index(kv[0]))
    lines = [f'{item_indent}<item quantity="{q}">{encode(t)}</item>' for q, t in ordered]
    return "\n" + "\n".join(lines) + "\n" + indent


def replace(text: str, element: Element, new: str | dict[str, str]) -> str:
    """`text` with the value of `element` changed (only its inner text)."""
    if element.kind == "string":
        return text[: element.inner_start] + encode(new) + text[element.inner_end :]
    current = {item.quantity: item for item in element.items}
    if set(current) == set(new):
        # Same quantities: change each item's text in place, from the end.
        for item in sorted(element.items, key=lambda i: -i.start):
            if decode(item.raw) != new[item.quantity]:
                text = text[: item.start] + encode(new[item.quantity]) + text[item.end :]
        return text
    indent = _indent_before(text, element.start)
    item_indent = (
        _indent_before(text, text.rfind("<item", element.start, element.end))
        if element.items
        else indent + "    "
    )
    return (
        text[: element.inner_start]
        + _plural_items(new, indent, item_indent)
        + text[element.inner_end :]
    )


def render(name: str, new: str | dict[str, str], indent: str = "    ") -> str:
    if isinstance(new, str):
        return f'{indent}<string name="{name}">{encode(new)}</string>'
    return f'{indent}<plurals name="{name}">{_plural_items(new, indent, indent + "    ")}</plurals>'


def insert(text: str, after: str | None, name: str, new: str | dict[str, str]) -> str:
    """`text` with a new element, on the line after element `after` (else first)."""
    elements = {e.name: e for e in scan(text)}
    if after and after in elements:
        pos = elements[after].end
        indent = _indent_before(text, elements[after].start)
    else:
        match = _RESOURCES.search(_COMMENT.sub(lambda m: " " * len(m.group(0)), text))
        if not match:
            raise AndroidXmlError("no <resources> element")
        pos = match.end()
        indent = "    "
    return text[:pos] + "\n" + render(name, new, indent) + text[pos:]


EMPTY = '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n</resources>\n'
