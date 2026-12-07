"""Translation files of one kind, as the tool sees them: English source entries, the
translations of a language, conversion to and from Tolgee's ICU texts, edits and checks.

Three kinds, set in config/*.toml:
  i18next    web interface: natural language keys (the English text is the key),
             `locales/en.json` holds only plural forms (`key_one`, `key_other`); the keys
             come from the code (`web/scripts/check-i18n.mjs --keys`).
  flat-json  {key: text} per language, English complete (maintenance page).
  android    res/values/*.xml (English) and res/values-<lang>/ (same file names).
"""

from __future__ import annotations

import json
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path

import android_xml
import icu
from report import Report
from workspace import Workspace

Value = str | dict[str, str]


@dataclass
class Source:
    """An English entry: the key, its English value, how to convert its translations."""

    key: str
    value: Value
    plural: bool
    plural_arg: str = "count"
    file: str = ""  # Android: the file of res/values holding it
    info: icu.AndroidInfo | None = None


class ResourceError(ValueError):
    pass


def canonical(value: Value) -> str:
    return json.dumps(value, ensure_ascii=False, sort_keys=True)


def is_empty(value: Value) -> bool:
    return (
        not value.strip() if isinstance(value, str) else not any(v.strip() for v in value.values())
    )


def strict_json(data: bytes, path: str) -> dict:
    """A JSON object of texts: UTF-8 without BOM, no duplicate keys."""
    if data.startswith(b"\xef\xbb\xbf"):
        raise ResourceError(f"{path}: starts with a byte order mark (save as UTF-8 without BOM)")
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as error:
        raise ResourceError(f"{path}: not UTF-8 ({error})") from None

    def pairs(items):
        seen = {}
        for key, val in items:
            if key in seen:
                raise ResourceError(f"{path}: duplicate key {key!r}")
            seen[key] = val
        return seen

    try:
        loaded = json.loads(text, object_pairs_hook=pairs)
    except json.JSONDecodeError as error:
        raise ResourceError(f"{path}: invalid JSON ({error})") from None
    if not isinstance(loaded, dict):
        raise ResourceError(f"{path}: not a JSON object")
    for key, val in loaded.items():
        if not isinstance(val, str):
            raise ResourceError(f"{path}: {key!r} is not a text")
    return loaded


def dump_json(data: dict) -> str:
    return json.dumps(data, indent=2, ensure_ascii=False) + "\n"


class Resource:
    kind = ""

    def __init__(self, conf: dict, base_language: str):
        self.namespace = conf.get("namespace", "")
        self.base = base_language
        self.conf = conf

    # Overridden below.
    def source(self, ws: Workspace) -> dict[str, Source]:
        raise NotImplementedError

    def load(self, ws: Workspace, lang: str) -> dict[str, Value]:
        raise NotImplementedError

    def to_icu(self, value: Value, src: Source) -> str:
        raise NotImplementedError

    def from_icu(self, text: str, src: Source, lang: str) -> Value:
        raise NotImplementedError

    def apply(
        self, ws: Workspace, lang: str, sources: dict[str, Source], updates: dict[str, Value]
    ) -> None:
        raise NotImplementedError

    def validate(
        self, ws: Workspace, langs: list[str], report: Report, base_ws: Workspace | None
    ) -> None:
        raise NotImplementedError

    def label(self) -> str:
        return self.namespace or "default namespace"

    # Shared checks -----------------------------------------------------------------------

    def placeholder_problems(self, value: Value, src: Source) -> tuple[list[str], list[str]]:
        """(errors, warnings) of a translation's placeholders against the English text."""
        raise NotImplementedError

    def check_translations(
        self,
        path: str,
        lang: str,
        values: dict[str, Value],
        sources: dict[str, Source],
        report: Report,
    ) -> None:
        missing = [k for k in sources if k not in values]
        for key, val in values.items():
            src = sources.get(key)
            if src is None:
                report.error(f"{path}: {key!r} is not an English text any more (unused key)")
                continue
            if is_empty(val):
                report.error(f"{path}: {key!r} is empty (remove it to show the English text)")
                continue
            if src.plural != isinstance(val, dict):
                report.error(f"{path}: {key!r} should {'' if src.plural else 'not '}be a plural")
                continue
            if isinstance(val, dict):
                self.check_plural(path, lang, key, val, report)
            errors, warnings = self.placeholder_problems(val, src)
            for message in errors:
                report.error(f"{path}: {key!r}: {message}")
            for message in warnings:
                report.warning(f"{path}: {key!r}: {message}")
        if missing:
            shown = ", ".join(repr(k) for k in missing[:5])
            more = f" and {len(missing) - 5} more" if len(missing) > 5 else ""
            report.warning(
                f"{path}: {len(missing)} texts not translated yet, shown in English ({shown}{more})"
            )

    @staticmethod
    def check_plural(path: str, lang: str, key: str, forms: dict[str, str], report: Report) -> None:
        bad = [q for q in forms if q not in icu.CATEGORIES]
        if bad:
            report.error(f"{path}: {key!r}: unknown plural forms {bad}")
        if "other" not in forms:
            report.error(f"{path}: {key!r}: plural without the 'other' form")
        expected = icu.categories(lang)
        unused = [q for q in forms if q in icu.CATEGORIES and q not in expected]
        if unused:
            report.warning(f"{path}: {key!r}: plural forms {unused} are not used in {lang!r}")
        lacking = [q for q in expected if q not in forms and q != "many"]
        if lacking:
            report.warning(
                f"{path}: {key!r}: plural forms {lacking} missing for {lang!r} ('other' is used)"
            )

    def check_deleted(
        self,
        ws: Workspace,
        base_ws: Workspace | None,
        langs: list[str],
        sources: dict[str, Source],
        report: Report,
    ) -> None:
        if base_ws is None:
            return
        for lang in langs:
            try:
                before = self.load(base_ws, lang)
                after = self.load(ws, lang)
            except (ResourceError, android_xml.AndroidXmlError):
                continue
            gone = [k for k in before if k not in after and k in sources]
            for key in gone:
                report.error(
                    f"{lang}: translation of {key!r} deleted although the English text still exists"
                )


# --- i18next and flat JSON ---------------------------------------------------------------


class JsonResource(Resource):
    """`path` with `{lang}`; kind i18next (plurals, keys from the code) or flat-json."""

    def __init__(self, conf: dict, base_language: str, root: Path):
        super().__init__(conf, base_language)
        self.kind = conf["kind"]
        self.path = conf["path"]
        self.root = root

    def file(self, lang: str) -> str:
        return self.path.format(lang=lang)

    def _read(self, ws: Workspace, lang: str) -> dict[str, str] | None:
        data = ws.read(self.file(lang))
        return None if data is None else strict_json(data, self.file(lang))

    def _keys(self) -> list[str]:
        if "keys_file" in self.conf:
            return json.loads((self.root / self.conf["keys_file"]).read_text(encoding="utf-8"))
        command = self.conf["keys_command"]
        try:
            done = subprocess.run(
                command, cwd=self.root, capture_output=True, text=True, check=True, timeout=120
            )
        except (OSError, subprocess.SubprocessError) as error:
            raise ResourceError(
                f"cannot list the web texts with {' '.join(command)}: {error}"
            ) from None
        keys = json.loads(done.stdout)
        if not isinstance(keys, list) or not all(isinstance(k, str) for k in keys):
            raise ResourceError("the key list is not a JSON list of texts")
        return keys

    def source(self, ws: Workspace) -> dict[str, Source]:
        english = self._read(ws, self.base)
        if english is None:
            raise ResourceError(f"{self.file(self.base)} is missing")
        if self.kind == "flat-json":
            return {k: Source(k, v, False) for k, v in english.items()}
        sources = {}
        for key in self._keys():
            if "{{count}}" in key:
                forms = {
                    q: english[f"{key}_{q}"] for q in icu.CATEGORIES if f"{key}_{q}" in english
                }
                sources[key] = Source(key, forms, True)
            else:
                sources[key] = Source(key, english.get(key, key), False)
        return sources

    def _plural_bases(self, sources: dict[str, Source]) -> set[str]:
        return {k for k, s in sources.items() if s.plural}

    def load(
        self, ws: Workspace, lang: str, sources: dict[str, Source] | None = None
    ) -> dict[str, Value]:
        flat = self._read(ws, lang) or {}
        if self.kind == "flat-json":
            return flat
        values: dict[str, Value] = {}
        for key, val in flat.items():
            match = re.fullmatch(r"(.*)_(zero|one|two|few|many|other)", key, re.S)
            if match and "{{count}}" in match.group(1):
                forms = values.setdefault(match.group(1), {})
                if isinstance(forms, dict):
                    forms[match.group(2)] = val
            else:
                values[key] = val
        return values

    def to_icu(self, value: Value, src: Source) -> str:
        return icu.i18next_to_icu(value)

    def from_icu(self, text: str, src: Source, lang: str) -> Value:
        return icu.icu_to_i18next(text, src.plural, lang)

    def placeholder_problems(self, value: Value, src: Source) -> tuple[list[str], list[str]]:
        english = set().union(
            *(
                icu.i18next_vars(t)
                for t in ([src.value] if isinstance(src.value, str) else src.value.values())
            )
        )
        texts = [value] if isinstance(value, str) else list(value.values())
        errors, warnings = [], []
        found: set[str] = set()
        for text in texts:
            if "$t(" in text:
                errors.append("nested translations ($t) are not allowed")
            if text.count("{{") != text.count("}}"):
                errors.append("unbalanced {{ }}")
            found |= icu.i18next_vars(text)
        unknown = found - english
        if unknown:
            errors.append(f"unknown placeholders {sorted(unknown)} (English has {sorted(english)})")
        lacking = english - found - ({"count"} if src.plural else set())
        if lacking:
            warnings.append(f"placeholders {sorted(lacking)} not used")
        return errors, warnings

    def apply(
        self, ws: Workspace, lang: str, sources: dict[str, Source], updates: dict[str, Value]
    ) -> None:
        current = self._read(ws, lang) or {}
        data = dict(current)
        for key, val in updates.items():
            if isinstance(val, dict):
                # The forms of a plural are replaced together.
                for q in icu.CATEGORIES:
                    if q in val:
                        data[f"{key}_{q}"] = val[q]
                    else:
                        data.pop(f"{key}_{q}", None)
            else:
                data[key] = val
        # Keys already there keep their place; new keys follow, in the order received.
        ordered = {k: data[k] for k in current if k in data}
        ordered.update({k: v for k, v in data.items() if k not in ordered})
        ws.write(self.file(lang), dump_json(ordered))

    def validate(
        self, ws: Workspace, langs: list[str], report: Report, base_ws: Workspace | None
    ) -> None:
        try:
            sources = self.source(ws)
        except ResourceError as error:
            report.error(str(error))
            return
        english_path = self.file(self.base)
        if self.kind == "i18next":
            english = self._read(ws, self.base) or {}
            for key, src in sources.items():
                if src.plural and not {"one", "other"} <= set(src.value):
                    report.error(f"{english_path}: plural {key!r} needs {key}_one and {key}_other")
            known = {f"{k}_{q}" for k in self._plural_bases(sources) for q in icu.CATEGORIES} | set(
                sources
            )
            for key in english:
                if key not in known:
                    report.error(f"{english_path}: {key!r} is not used")
        else:
            for key, val in sources.items():
                if not val.value.strip():
                    report.error(f"{english_path}: {key!r} is empty")
        for lang in langs:
            path = self.file(lang)
            try:
                values = self.load(ws, lang)
            except ResourceError as error:
                report.error(str(error))
                continue
            if ws.read(path) is None:
                report.warning(f"{path} does not exist yet (everything in English)")
                continue
            self.check_translations(path, lang, values, sources, report)
        self.check_deleted(ws, base_ws, langs, sources, report)


# --- Android -----------------------------------------------------------------------------


def android_folder(lang: str) -> str:
    """values-fr, values-pt-rBR, values-b+sr+Latn."""
    parts = lang.replace("_", "-").split("-")
    if len(parts) == 1:
        return f"values-{parts[0]}"
    if len(parts) == 2 and len(parts[1]) == 2:
        return f"values-{parts[0]}-r{parts[1].upper()}"
    return "values-b+" + "+".join(parts)


class AndroidResource(Resource):
    kind = "android"

    def __init__(self, conf: dict, base_language: str, root: Path):
        super().__init__(conf, base_language)
        self.res = conf["res_dir"].rstrip("/")

    def folder(self, lang: str) -> str:
        return f"{self.res}/values" if lang == self.base else f"{self.res}/{android_folder(lang)}"

    def files(self, ws: Workspace, lang: str) -> dict[str, list[android_xml.Element]]:
        """Scanned resource files of a language folder that hold strings."""
        folder = self.folder(lang)
        out = {}
        for name in ws.listdir(folder):
            if not name.endswith(".xml"):
                continue
            path = f"{folder}/{name}"
            data = ws.read(path)
            if data is None:
                continue
            try:
                text = data.decode("utf-8")
            except UnicodeDecodeError as error:
                raise ResourceError(f"{path}: not UTF-8 ({error})") from None
            elements = android_xml.scan(text)
            if elements:
                android_xml.check_xml(text)
                out[name] = elements
        return out

    def source(self, ws: Workspace) -> dict[str, Source]:
        sources = {}
        for name, elements in self.files(ws, self.base).items():
            for element in elements:
                if not element.translatable or element.markup or element.kind == "string-array":
                    continue
                val = android_xml.value(element)
                info = icu.android_info(val, element.formatted)
                sources[element.name] = Source(
                    element.name,
                    val,
                    element.kind == "plurals",
                    icu.android_plural_arg(info),
                    name,
                    info,
                )
        return sources

    def load(self, ws: Workspace, lang: str) -> dict[str, Value]:
        values = {}
        for elements in self.files(ws, lang).values():
            for element in elements:
                if element.kind != "string-array" and not element.markup:
                    values[element.name] = android_xml.value(element)
        return values

    def to_icu(self, value: Value, src: Source) -> str:
        return icu.android_to_icu(value, src.info)

    def from_icu(self, text: str, src: Source, lang: str) -> Value:
        return icu.icu_to_android(text, src.plural, lang, src.info)

    def placeholder_problems(self, value: Value, src: Source) -> tuple[list[str], list[str]]:
        if not src.info.formatted:
            return [], []
        english = src.info.tokens
        errors, warnings = [], []
        used: set[int] = set()
        for text in [value] if isinstance(value, str) else value.values():
            tokens = icu.android_tokens(text)
            positional = [m for m in icu.ANDROID_TOKEN.finditer(text) if m.group(3) not in "%n"]
            if len(positional) > 1 and any(not m.group(1) for m in positional):
                errors.append("several arguments must be numbered (%1$s, %2$s)")
            for index, token in tokens.items():
                if index not in english:
                    errors.append(
                        f"unknown argument {token} (English has {sorted(english.values())})"
                    )
                elif icu.token_type(token) != icu.token_type(english[index]):
                    errors.append(
                        f"{token} where English has {english[index]} (wrong type crashes the app)"
                    )
                used.add(index)
        lacking = [english[i] for i in english if i not in used and i != src.info.plural_index]
        if lacking:
            warnings.append(f"arguments {lacking} not used")
        return errors, warnings

    def apply(
        self, ws: Workspace, lang: str, sources: dict[str, Source], updates: dict[str, Value]
    ) -> None:
        folder = self.folder(lang)
        order = {}
        for key, src in sources.items():
            order.setdefault(src.file, []).append(key)
        for key, val in updates.items():
            located = None
            for name, elements in self.files(ws, lang).items():
                for element in elements:
                    if element.name == key and element.kind != "string-array":
                        located = (name, element)
            if located:
                name, element = located
                path = f"{folder}/{name}"
                ws.write(path, android_xml.replace(ws.text(path), element, val))
                continue
            src = sources[key]
            path = f"{folder}/{src.file}"
            text = ws.text(path) or android_xml.EMPTY
            present = {e.name for e in android_xml.scan(text)}
            keys = order[src.file]
            before = [k for k in keys[: keys.index(key)] if k in present]
            ws.write(path, android_xml.insert(text, before[-1] if before else None, key, val))

    def validate(
        self, ws: Workspace, langs: list[str], report: Report, base_ws: Workspace | None
    ) -> None:
        try:
            base_files = self.files(ws, self.base)
            sources = self.source(ws)
        except (ResourceError, android_xml.AndroidXmlError) as error:
            report.error(f"{self.folder(self.base)}: {error}")
            return
        base_elements = {e.name: e for elements in base_files.values() for e in elements}
        self._check_folder(self.folder(self.base), base_files, None, report)
        for lang in langs:
            folder = self.folder(lang)
            try:
                files = self.files(ws, lang)
            except (ResourceError, android_xml.AndroidXmlError) as error:
                report.error(f"{folder}: {error}")
                continue
            if not files:
                report.warning(f"{folder} has no strings yet (everything in English)")
                continue
            self._check_folder(folder, files, base_elements, report)
            values = {}
            for name, elements in files.items():
                for element in elements:
                    base = base_elements.get(element.name)
                    where = f"{folder}/{name}: {element.name!r}"
                    if base is None:
                        report.error(
                            f"{where} is not in values/ (no English fallback: the app would crash)"
                        )
                    elif not base.translatable:
                        report.error(f'{where} is translatable="false" in values/')
                    elif base.kind != element.kind:
                        report.error(f"{where} is a {element.kind}, a {base.kind} in values/")
                    elif element.kind == "string-array":
                        if len(element.items) != len(base.items):
                            report.error(
                                f"{where} has {len(element.items)} items, {len(base.items)} in values/"
                            )
                    elif not element.markup and element.name in sources:
                        values[element.name] = android_xml.value(element)
            self.check_translations(folder, lang, values, sources, report)
        self.check_deleted(ws, base_ws, langs, sources, report)

    @staticmethod
    def _check_folder(
        folder: str, files: dict[str, list[android_xml.Element]], base: dict | None, report: Report
    ) -> None:
        seen: dict[str, str] = {}
        for name, elements in files.items():
            for element in elements:
                where = f"{folder}/{name}: {element.name!r}"
                if not element.name:
                    report.error(f"{folder}/{name}: an element has no name")
                    continue
                if element.name in seen:
                    report.error(f"{where} is also in {seen[element.name]}")
                seen[element.name] = name
                raws = [element.raw] if element.kind == "string" else [i.raw for i in element.items]
                base_raw = ""
                if base and element.name in base:
                    b = base[element.name]
                    base_raw = b.raw if b.kind == "string" else (b.items[0].raw if b.items else "")
                for raw in raws:
                    for problem in android_xml.escaping_problems(raw):
                        if problem.startswith("starts with") and base_raw.lstrip()[:1] in (
                            "@",
                            "?",
                        ):
                            continue
                        report.error(f"{where}: {problem}")
                if element.kind == "plurals":
                    quantities = [i.quantity for i in element.items]
                    if len(set(quantities)) != len(quantities):
                        report.error(f"{where}: a plural quantity appears twice")


def make(conf: dict, base_language: str, root: Path) -> Resource:
    kind = conf.get("kind")
    if kind in ("i18next", "flat-json"):
        return JsonResource(conf, base_language, root)
    if kind == "android":
        return AndroidResource(conf, base_language, root)
    raise ResourceError(f"unknown resource kind {kind!r}")
