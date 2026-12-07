"""Helpers shared by the commands: the local catalog of a project and Tolgee's keys."""

from __future__ import annotations

import re
from dataclasses import dataclass

import icu
from config import ConfigError, Project
from report import Report
from resources import Resource, Source, is_empty
from workspace import Workspace

Key = tuple[str, str]  # (namespace, key name); "" is the default namespace


@dataclass
class Local:
    resource: Resource
    source: Source
    english_icu: str


def local_catalog(project: Project, ws: Workspace, report: Report) -> dict[Key, Local]:
    """English texts of every resource, converted to ICU. Texts that cannot be converted
    are reported and left out."""
    out: dict[Key, Local] = {}
    for resource in project.resources:
        for key, src in resource.source(ws).items():
            try:
                english = resource.to_icu(src.value, src)
                icu.parse(english)
            except icu.FormatError as error:
                report.error(
                    f"{resource.label()}: English {key!r} cannot be sent to Tolgee: {error}"
                )
                continue
            out[(resource.namespace, key)] = Local(resource, src, english)
    return out


def remote_index(keys: list[dict]) -> dict[Key, dict]:
    return {
        (k.get("keyNamespace") or "", k["keyName"]): k
        for k in keys
        if isinstance(k, dict) and "keyName" in k
    }


def remote_text(key: dict, lang: str) -> str:
    translation = (key.get("translations") or {}).get(lang) or {}
    return translation.get("text") or ""


def check_remote_project(project: Project, client, report: Report, strict: bool) -> None:
    """The Tolgee project has namespaces when the configuration uses them."""
    info = client.project()
    if project.uses_namespaces and info.get("useNamespaces") is False:
        message = f"{project.title}: enable namespaces in Tolgee (Project settings → Advanced → Use namespaces)"
        if strict:
            raise ConfigError(message)
        report.error(message)
    report.info(f"Tolgee project {info.get('name', '?')} (id {client.project_id})")


def check_languages(project: Project, client, report: Report) -> list[str]:
    """Problems with the languages of the Tolgee project (base language, targets)."""
    languages = client.languages()
    tags = {lang.get("tag") for lang in languages}
    base = [lang.get("tag") for lang in languages if lang.get("base")]
    problems = []
    if base and base[0] != project.base_language:
        problems.append(
            f"the base language on Tolgee is {base[0]!r}, it must be {project.base_language!r}"
        )
    missing = [lang for lang in [project.base_language, *project.languages] if lang not in tags]
    if missing:
        problems.append(
            f"languages missing on Tolgee: {', '.join(missing)} (Project settings → Languages)"
        )
    for problem in problems:
        report.error(f"{project.title}: {problem}")
    return problems


def words(text: str) -> int:
    return len(re.findall(r"\w+", text))


__all__ = ["Key", "Local", "local_catalog", "remote_index", "remote_text", "is_empty", "words"]
