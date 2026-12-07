"""Project settings: config/<project>.toml, plus the Tolgee address, project id and API
key read from the environment (never from files of the repository)."""

from __future__ import annotations

import os
import tomllib
from dataclasses import dataclass, field
from pathlib import Path

import resources

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
PROJECTS = ("server", "app")
DEFAULT_API_URL = "https://app.tolgee.io"


class ConfigError(Exception):
    """Wrong settings (exit code 2)."""


class MissingCredentials(ConfigError):
    """No project id or API key in the environment (exit code 3)."""


@dataclass
class Project:
    name: str
    title: str
    base_language: str
    languages: list[str]
    project_id_env: str
    api_key_env: str
    resources: list[resources.Resource]
    root: Path
    lock_file: str
    raw: dict = field(default_factory=dict)

    def resource(self, namespace: str) -> resources.Resource | None:
        return next((r for r in self.resources if r.namespace == namespace), None)

    @property
    def uses_namespaces(self) -> bool:
        return any(r.namespace for r in self.resources)

    def credentials(self) -> tuple[str, int, str]:
        """(API URL, project id, API key)."""
        url = os.environ.get("TOLGEE_API_URL", "").strip() or DEFAULT_API_URL
        project_id = os.environ.get(self.project_id_env, "").strip()
        key = os.environ.get(self.api_key_env, "").strip()
        missing = [
            n for n, v in ((self.project_id_env, project_id), (self.api_key_env, key)) if not v
        ]
        if missing:
            raise MissingCredentials(
                f"{self.title}: set {' and '.join(missing)} (GitHub: repository variable "
                f"{self.project_id_env}, secret TOLGEE_{self.name.upper()}_READ_API_KEY or _WRITE_API_KEY)"
            )
        if not project_id.isdigit():
            raise ConfigError(f"{self.project_id_env} must be a number, got {project_id!r}")
        return url.rstrip("/"), int(project_id), key


def load(name: str, root: Path | None = None, config_dir: Path | None = None) -> Project:
    root = Path(root or ROOT)
    path = Path(config_dir or HERE / "config") / f"{name}.toml"
    try:
        raw = tomllib.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        raise ConfigError(f"no configuration {path}") from None
    except tomllib.TOMLDecodeError as error:
        raise ConfigError(f"{path}: {error}") from None
    try:
        base = raw["base_language"]
        made = [resources.make(r, base, root) for r in raw["resources"]]
        namespaces = [r.namespace for r in made]
        if len(set(namespaces)) != len(namespaces):
            raise ConfigError(f"{path}: two resources share a namespace")
        return Project(
            name=name,
            title=raw["title"],
            base_language=base,
            languages=list(raw["languages"]),
            project_id_env=raw["project_id_env"],
            api_key_env=raw["api_key_env"],
            resources=made,
            root=root,
            lock_file=raw.get("lock_file", f"scripts/translations/state/{name}.lock.json"),
            raw=raw,
        )
    except (KeyError, TypeError, resources.ResourceError) as error:
        raise ConfigError(f"{path}: bad configuration ({error})") from None


def selected(project: str) -> list[str]:
    return list(PROJECTS) if project == "all" else [project]
