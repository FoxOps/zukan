#!/usr/bin/env python3
"""Synchronize Zukan's translations with Tolgee (development time only; the applications
never call Tolgee). See scripts/translations/README.md.

  python3 scripts/translations/sync.py validate  --project all [--base-ref origin/dev]
  python3 scripts/translations/sync.py push      --project server [--dry-run]
  python3 scripts/translations/sync.py pull      --project app [--dry-run] [--accept-remote]
  python3 scripts/translations/sync.py bootstrap --project all [--apply] [--state TRANSLATED]

Exit codes: 0 ok, 1 blocking problems (validation errors, invalid pulled files),
2 configuration error, 3 missing credentials, 4 Tolgee API or network error.
Each project runs on its own: an error in one does not stop the other.
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import android_xml  # noqa: E402
import archive  # noqa: E402
import bootstrap  # noqa: E402
import config  # noqa: E402
import pull  # noqa: E402
import push  # noqa: E402
import resources  # noqa: E402
import validate  # noqa: E402
from client import ApiError, Tolgee  # noqa: E402
from report import Report  # noqa: E402
from workspace import Workspace  # noqa: E402

OK, BLOCKING, CONFIG, CREDENTIALS, API = 0, 1, 2, 3, 4


def parser() -> argparse.ArgumentParser:
    main = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    sub = main.add_subparsers(dest="command", required=True)
    for name in ("validate", "push", "pull", "bootstrap"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--project", choices=[*config.PROJECTS, "all"], default="all")
        cmd.add_argument("--report", help="append a Markdown report to this file")
        cmd.add_argument("--root", help=argparse.SUPPRESS)
        cmd.add_argument("--config-dir", help=argparse.SUPPRESS)
        if name == "validate":
            cmd.add_argument(
                "--base-ref", help="git revision to detect deleted translations (e.g. origin/dev)"
            )
        if name in ("push", "pull"):
            cmd.add_argument(
                "--dry-run", action="store_true", help="show what would change, change nothing"
            )
        if name == "pull":
            cmd.add_argument(
                "--accept-remote",
                action="store_true",
                help="take Tolgee's translation in conflicts",
            )
        if name == "bootstrap":
            cmd.add_argument(
                "--apply", action="store_true", help="really import (default: dry run)"
            )
            cmd.add_argument("--state", choices=["REVIEWED", "TRANSLATED"], default="REVIEWED")
    return main


def run_one(args, name: str, transport=None) -> tuple[int, Report | None]:
    try:
        project = config.load(
            name,
            Path(args.root) if args.root else None,
            Path(args.config_dir) if args.config_dir else None,
        )
        ws = Workspace(project.root)
        if args.command == "validate":
            report = validate.run(project, ws, args.base_ref)
            return (BLOCKING if report.errors else OK), report
        url, project_id, key = project.credentials()
        access = (
            "write"
            if args.command == "push" or (args.command == "bootstrap" and args.apply)
            else "read"
        )
        extra = {"transport": transport} if transport else {}
        client = Tolgee(url, project_id, key, access=access, **extra)
        if args.command == "push":
            report = push.run(project, client, ws, args.dry_run)
        elif args.command == "pull":
            report = pull.run(project, client, ws, args.dry_run, args.accept_remote)
        else:
            report = bootstrap.run(project, client, ws, args.apply, args.state)
        return (BLOCKING if report.errors else OK), report
    except config.MissingCredentials as error:
        Report(name).error(str(error))
        return CREDENTIALS, None
    except (
        config.ConfigError,
        resources.ResourceError,
        android_xml.AndroidXmlError,
        ValueError,
    ) as error:
        if isinstance(error, archive.ArchiveError):
            Report(name).error(f"refused export: {error}")
            return API, None
        Report(name).error(str(error))
        return CONFIG, None
    except ApiError as error:
        Report(name).error(str(error))
        return API, None


def main(argv: list[str] | None = None, transport=None) -> int:
    args = parser().parse_args(argv)
    worst = OK
    for name in config.selected(args.project):
        code, report = run_one(args, name, transport)
        worst = max(worst, code)
        if report and args.report:
            with open(args.report, "a", encoding="utf-8") as handle:
                handle.write(report.markdown() + "\n")
        if code != OK and args.report and report is None:
            with open(args.report, "a", encoding="utf-8") as handle:
                handle.write(f"### {name}: failed (exit code {code}), see the job log\n\n")
    return worst


if __name__ == "__main__":
    os.environ.setdefault("PYTHONIOENCODING", "utf-8")
    sys.exit(main())
