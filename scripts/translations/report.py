"""What a command found and did: printed as it goes (GitHub annotations in Actions),
and written as Markdown for the job summary or the pull request description."""

from __future__ import annotations

import os
import sys


class Report:
    def __init__(self, title: str, quiet: bool = False):
        self.title = title
        self.errors: list[str] = []
        self.warnings: list[str] = []
        self.sections: dict[str, list[str]] = {}
        self.facts: list[str] = []
        self.quiet = quiet
        self.actions = os.environ.get("GITHUB_ACTIONS") == "true"

    def _print(self, level: str, message: str) -> None:
        if self.quiet:
            return
        if self.actions and level in ("error", "warning"):
            # One line, no workflow command injection from translated texts.
            safe = message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
            print(f"::{level}::{self.title}: {safe}", file=sys.stderr)
        else:
            prefix = {"error": "ERROR ", "warning": "warning ", "info": ""}[level]
            print(
                f"[{self.title}] {prefix}{message}",
                file=sys.stderr if level != "info" else sys.stdout,
            )

    def error(self, message: str) -> None:
        self.errors.append(message)
        self._print("error", message)

    def warning(self, message: str) -> None:
        self.warnings.append(message)
        self._print("warning", message)

    def info(self, message: str) -> None:
        self.facts.append(message)
        self._print("info", message)

    def add(self, section: str, line: str) -> None:
        """A line of a listed result (keys created, conflicts…), shown in the summary."""
        self.sections.setdefault(section, []).append(line)
        self._print("info", f"{section}: {line}")

    def markdown(self, limit: int = 50) -> str:
        lines = [f"### {self.title}", ""]
        lines += [f"- {fact}" for fact in self.facts]
        for name, entries in self.sections.items():
            lines += ["", f"**{name}** ({len(entries)})", ""]
            lines += [f"- {_code(e)}" for e in entries[:limit]]
            if len(entries) > limit:
                lines.append(f"- … and {len(entries) - limit} more")
        for name, entries in (("Errors", self.errors), ("Warnings", self.warnings)):
            if entries:
                lines += ["", f"**{name}** ({len(entries)})", ""]
                lines += [f"- {_code(e)}" for e in entries[:limit]]
                if len(entries) > limit:
                    lines.append(f"- … and {len(entries) - limit} more")
        return "\n".join(lines) + "\n"


def _code(text: str) -> str:
    # Translated texts may contain Markdown or HTML: show them literally.
    return text.replace("<", "&lt;").replace("@", "@​")
