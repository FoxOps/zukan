"""Offline checks of a project's translation files (no Tolgee, no credentials).

Blocking errors: syntax, encoding, duplicate or unknown keys, empty texts, placeholders
and plural forms, Android escaping and fallback, translations deleted by a change
(`--base-ref`). Warnings: texts not translated yet (the English text is shown), plural
forms a language lacks.
"""

from __future__ import annotations

import subprocess

from config import Project
from report import Report
from workspace import GitWorkspace, Workspace


def run(
    project: Project, ws: Workspace, base_ref: str | None = None, report: Report | None = None
) -> Report:
    report = report or Report(f"{project.title}: validation")
    base_ws = None
    if base_ref:
        try:
            base_ws = GitWorkspace(project.root, base_ref)
        except (subprocess.CalledProcessError, OSError):
            report.warning(f"cannot read {base_ref!r}: deleted translations are not checked")
    for resource in project.resources:
        resource.validate(ws, project.languages, report, base_ws)
    if not report.errors:
        report.info(f"no blocking problem, {len(report.warnings)} warnings")
    return report
