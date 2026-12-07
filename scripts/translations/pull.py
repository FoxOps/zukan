"""Tolgee → GitHub: reviewed translations only.

Tolgee exports the translations in state REVIEWED (suggestions and unreviewed texts are
never exported). Each one is converted to the repository format and checked against the
English text; then merged with what the repository has, using the lock file
`state/<project>.lock.json` (a fingerprint of each translation as last synchronized):

  repository has no translation           → Tolgee's is added
  repository unchanged since last sync    → Tolgee's replaces it
  repository changed since, differs       → conflict: reported, the repository's kept
  same text                               → nothing to do

English is never written; keys unknown to the repository are skipped; translations
Tolgee does not export are kept. All files are checked before anything is written.
"""

from __future__ import annotations

import hashlib
import json

import archive
import icu
import validate
from config import Project
from report import Report
from resources import Value, canonical, dump_json, is_empty
from workspace import Workspace


def fingerprint(value: Value) -> str:
    return hashlib.sha256(canonical(value).encode("utf-8")).hexdigest()[:16]


def read_lock(ws: Workspace, path: str) -> dict:
    data = ws.read(path)
    if data is None:
        return {}
    try:
        lock = json.loads(data.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        raise ValueError(f"{path} is not valid JSON: restore it from git") from None
    return lock.get("translations", {}) if isinstance(lock, dict) else {}


def export_body(project: Project, namespace: str) -> dict:
    body = {
        "format": "JSON",
        "messageFormat": "ICU",
        "structureDelimiter": "",
        "supportArrays": False,
        "zip": True,
        "languages": list(project.languages),
        "filterState": ["REVIEWED"],
        "fileStructureTemplate": "{languageTag}.{extension}",
    }
    if project.uses_namespaces:
        body["filterNamespace"] = [namespace]
    return body


def run(
    project: Project, client, ws: Workspace, dry_run: bool = False, accept_remote: bool = False
) -> Report:
    report = Report(f"{project.title}: pull{' (dry run)' if dry_run else ''}")
    lock = read_lock(ws, project.lock_file)
    new_lock: dict[str, dict[str, dict[str, str]]] = {}
    changed = 0
    for resource in project.resources:
        sources = resource.source(ws)
        ns_label = resource.namespace
        data = client.export(export_body(project, resource.namespace))
        exported = {} if data is None else archive.read_export(data)
        stray = sorted(set(exported) - set(project.languages))
        if stray:
            report.warning(f"languages not configured, ignored: {', '.join(stray)}")
        for lang in project.languages:
            remote = exported.get(lang, {})
            local = resource.load(ws, lang)
            locked = (lock.get(lang) or {}).get(ns_label) or {}
            kept: dict[str, str] = {}
            updates: dict[str, Value] = {}
            for key in sorted(remote):
                name = f"{lang} {ns_label + ':' if ns_label else ''}{key}"
                src = sources.get(key)
                if src is None:
                    report.add("Unknown or obsolete keys skipped", name)
                    continue
                try:
                    value = resource.from_icu(remote[key], src, lang)
                except icu.FormatError as error:
                    report.add("Translations refused (fix them on Tolgee)", f"{name}: {error}")
                    continue
                if is_empty(value):
                    continue
                errors, _ = resource.placeholder_problems(value, src)
                if errors:
                    report.add(
                        "Translations refused (fix them on Tolgee)", f"{name}: {'; '.join(errors)}"
                    )
                    continue
                mine = local.get(key)
                if mine == value:
                    kept[key] = fingerprint(value)
                elif mine is None or accept_remote or locked.get(key) == fingerprint(mine):
                    updates[key] = value
                    kept[key] = fingerprint(value)
                    report.add(
                        "Translations updated" if mine is not None else "Translations added", name
                    )
                else:
                    report.add(
                        "Conflicts (repository kept)",
                        f"{name}: the repository's translation changed since the last sync and differs from Tolgee's",
                    )
                    if key in locked:
                        kept[key] = locked[key]
            # Fingerprints of translations Tolgee did not export stay as they were.
            for key, value in locked.items():
                if key not in kept and key in sources and key in local:
                    kept[key] = value
            if kept:
                new_lock.setdefault(lang, {})[ns_label] = dict(sorted(kept.items()))
            if updates:
                resource.apply(ws, lang, sources, updates)
                changed += len(updates)

    lock_text = dump_json(
        {
            "_about": "Fingerprints of translations as last pulled from Tolgee (scripts/translations/README.md)",
            "translations": new_lock,
        }
    )
    if ws.read(project.lock_file) is not None or new_lock:
        ws.write(project.lock_file, lock_text)

    check = validate.run(
        project, ws, report=Report(f"{project.title}: validation of the pulled files", quiet=True)
    )
    for error in check.errors:
        report.error(f"after pull: {error}")
    if report.errors:
        report.info("nothing written: the pulled files would not be valid")
        return report
    files = ws.changed()
    if dry_run:
        report.info(f"{changed} translations would change in {len(files)} files")
    else:
        ws.commit()
        report.info(f"{changed} translations changed in {len(files)} files")
    for path in files:
        report.add("Files", path)
    report.info(f"{client.requests} requests to Tolgee")
    return report
