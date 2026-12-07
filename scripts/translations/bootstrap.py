"""First import of the repository's translations into Tolgee (run by hand, once).

Dry run by default: compares the repository with the Tolgee project and prints what
would happen. With --apply: creates missing keys with their English text and the
repository's translations (marked REVIEWED: they are the released ones, unless
--state TRANSLATED), and fills translations empty on Tolgee. A translation that exists
on Tolgee is never overwritten: if it differs it is reported as a conflict. Running it
again only does what is still missing.
"""

from __future__ import annotations

import icu
from common import (
    check_languages,
    check_remote_project,
    local_catalog,
    remote_index,
    remote_text,
    words,
)
from config import ConfigError, Project
from report import Report
from resources import is_empty
from workspace import Workspace

FREE_WORDS = 30_000


def run(
    project: Project, client, ws: Workspace, apply: bool = False, state: str = "REVIEWED"
) -> Report:
    report = Report(f"{project.title}: bootstrap{'' if apply else ' (dry run)'}")
    local = local_catalog(project, ws, report)
    if report.errors:
        return report
    check_remote_project(project, client, report, strict=apply)
    if check_languages(project, client, report) and apply:
        raise ConfigError(f"{project.title}: fix the languages of the Tolgee project first")
    languages = [project.base_language, *project.languages]
    remote = remote_index(client.translations(languages))

    # The repository's texts of every language, as ICU.
    texts: dict[tuple, dict[str, str]] = {}
    total_words = 0
    loaded = {
        (id(r), lang): r.load(ws, lang) for r in project.resources for lang in project.languages
    }
    for key, item in local.items():
        per_lang = {project.base_language: item.english_icu}
        for lang in project.languages:
            value = loaded[(id(item.resource), lang)].get(key[1])
            if value is None or is_empty(value):
                continue
            try:
                per_lang[lang] = item.resource.to_icu(value, item.source)
            except icu.FormatError as error:
                report.error(f"{lang} {key[1]!r}: cannot be sent to Tolgee: {error}")
        texts[key] = per_lang
        total_words += sum(words(t) for t in per_lang.values())
    report.info(
        f"{len(local)} keys, {sum(len(t) for t in texts.values())} texts, about {total_words} words in {len(languages)} languages"
    )
    if total_words > FREE_WORDS * 0.8:
        report.warning(
            f"about {total_words} words: Tolgee Cloud Free hosts {FREE_WORDS} words per organization "
            "(both projects together); see 'Quotas' in scripts/translations/README.md"
        )

    plan_new, plan_fill, conflicts, identical = [], [], [], 0
    for key, per_lang in texts.items():
        found = remote.get(key)
        name = f"{key[0]}:{key[1]}" if key[0] else key[1]
        if found is None:
            plan_new.append((key, per_lang))
            continue
        fill = {}
        for lang, text in per_lang.items():
            current = remote_text(found, lang)
            if not current:
                fill[lang] = text
            elif icu.same(current, text):
                identical += 1
            elif lang == project.base_language:
                report.add("English differs on Tolgee (the next push updates it)", name)
            else:
                conflicts.append(f"{lang} {name}")
        if fill:
            plan_fill.append((key, fill))
    for name in conflicts:
        report.add("Conflicts: different translation on Tolgee (kept, not overwritten)", name)
    remote_only = sorted(k for k in remote if k not in local)
    for namespace, key in remote_only:
        report.add("Keys only on Tolgee (left alone)", f"{namespace}:{key}" if namespace else key)
    report.info(
        f"{len(plan_new)} keys to create, {sum(len(f) for _, f in plan_fill)} empty translations to fill, "
        f"{identical} already identical, {len(conflicts)} conflicts"
    )
    if report.errors or not apply:
        if not apply:
            report.info("dry run: nothing was changed on Tolgee")
        return report

    for (namespace, key), per_lang in plan_new:
        item = local[(namespace, key)]
        body = {"name": key, "translations": per_lang, "isPlural": item.source.plural}
        if namespace:
            body["namespace"] = namespace
        if item.source.plural:
            body["pluralArgName"] = item.source.plural_arg
        targets = {lang: state for lang in per_lang if lang != project.base_language}
        if targets:
            body["states"] = targets
        client.create_key(body)
    for (namespace, key), fill in plan_fill:
        answer = client.set_translations(key, namespace, fill)
        for lang, translation in (answer.get("translations") or {}).items():
            if (
                lang != project.base_language
                and lang in fill
                and state == "REVIEWED"
                and translation.get("id")
            ):
                client.set_state(translation["id"], state)
    report.info(
        f"done: {len(plan_new)} keys created, {len(plan_fill)} keys completed ({client.requests} requests)"
    )
    return report
