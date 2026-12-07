"""GitHub → Tolgee: English texts (keys and source strings) only.

New keys are created, changed English texts updated (Tolgee then marks the translations
of that key as outdated and back to "translated" for review). Translations are never
sent or changed, keys never deleted: keys gone from the repository are reported as
obsolete. Nothing is written when nothing changed.
"""

from __future__ import annotations

import icu
from client import ApiError
from common import check_remote_project, local_catalog, remote_index, remote_text
from config import ConfigError, Project
from report import Report
from workspace import Workspace


def check_auto_translation(client, report: Report, dry_run: bool) -> None:
    """Machine translation must not start by itself when English texts change."""
    try:
        settings = client.auto_translation_settings()
    except ApiError as error:
        report.warning(
            f"cannot read the auto-translation settings ({error}); make sure machine translation is off"
        )
        return
    if any(s.get("usingMachineTranslation") for s in settings):
        message = "machine translation runs automatically on new texts in Tolgee: turn it off (Project settings → Machine translation → Auto translation)"
        if dry_run:
            report.error(message)
        else:
            raise ConfigError(message)
    if any(s.get("usingTranslationMemory") for s in settings):
        report.warning(
            "translation memory fills new texts automatically (unreviewed suggestions; free, not pulled until reviewed)"
        )


def run(project: Project, client, ws: Workspace, dry_run: bool = False) -> Report:
    report = Report(f"{project.title}: push{' (dry run)' if dry_run else ''}")
    local = local_catalog(project, ws, report)
    if report.errors:
        return report
    check_remote_project(project, client, report, strict=not dry_run)
    check_auto_translation(client, report, dry_run)
    base = project.base_language
    remote = remote_index(client.translations([base]))
    report.info(f"{len(local)} English texts in the repository, {len(remote)} keys on Tolgee")

    created = updated = 0
    for (namespace, key), item in local.items():
        found = remote.get((namespace, key))
        name = f"{namespace}:{key}" if namespace else key
        if found is None:
            report.add("New keys", name)
            if not dry_run:
                body = {
                    "name": key,
                    "translations": {base: item.english_icu},
                    "isPlural": item.source.plural,
                }
                if namespace:
                    body["namespace"] = namespace
                if item.source.plural:
                    body["pluralArgName"] = item.source.plural_arg
                client.create_key(body)
            created += 1
            continue
        if bool(found.get("keyIsPlural")) != item.source.plural:
            report.error(
                f"{name!r} is {'' if found.get('keyIsPlural') else 'not '}a plural on Tolgee: change it there (key settings) by hand"
            )
            continue
        current = remote_text(found, base)
        if current and icu.same(current, item.english_icu):
            continue
        report.add("English texts changed", name)
        if not dry_run:
            client.set_translations(key, namespace, {base: item.english_icu})
        updated += 1

    obsolete = sorted(k for k in remote if k not in local)
    for namespace, key in obsolete:
        report.add(
            "Obsolete keys on Tolgee (not deleted)", f"{namespace}:{key}" if namespace else key
        )
    verb = "to create" if dry_run else "created"
    report.info(
        f"{created} keys {verb}, {updated} English texts {'to update' if dry_run else 'updated'}, {len(obsolete)} obsolete keys"
    )
    report.info(f"{client.requests} requests to Tolgee")
    return report
