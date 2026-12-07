"""Repository files as seen by the tool: the working tree, changes waiting to be written
(so that generated files are validated before the repository is touched), or the files
of another git revision (to detect translations deleted by a change)."""

from __future__ import annotations

import subprocess
from pathlib import Path


class Workspace:
    def __init__(self, root: Path):
        self.root = Path(root)
        self.pending: dict[str, bytes] = {}

    def read(self, path: str) -> bytes | None:
        if path in self.pending:
            return self.pending[path]
        file = self.root / path
        return file.read_bytes() if file.is_file() else None

    def text(self, path: str) -> str | None:
        data = self.read(path)
        return None if data is None else data.decode("utf-8")

    def listdir(self, path: str) -> list[str]:
        names = set()
        folder = self.root / path
        if folder.is_dir():
            names.update(p.name for p in folder.iterdir())
        prefix = path.rstrip("/") + "/"
        names.update(p[len(prefix) :].split("/")[0] for p in self.pending if p.startswith(prefix))
        return sorted(names)

    def write(self, path: str, data: str | bytes) -> None:
        if isinstance(data, str):
            data = data.encode("utf-8")
        self.pending[path] = data

    def changed(self) -> list[str]:
        """Pending files whose content differs from the working tree."""
        out = []
        for path, data in sorted(self.pending.items()):
            file = self.root / path
            if not file.is_file() or file.read_bytes() != data:
                out.append(path)
        return out

    def commit(self) -> list[str]:
        written = self.changed()
        for path in written:
            file = self.root / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(self.pending[path])
        self.pending.clear()
        return written


class GitWorkspace(Workspace):
    """Read-only files of a git revision (`--base-ref`)."""

    def __init__(self, root: Path, ref: str):
        super().__init__(root)
        self.ref = ref
        listing = subprocess.run(
            ["git", "-C", str(root), "ls-tree", "-r", "--name-only", ref],
            capture_output=True,
            text=True,
            check=True,
        )
        self.files = set(listing.stdout.splitlines())

    def read(self, path: str) -> bytes | None:
        if path not in self.files:
            return None
        shown = subprocess.run(
            ["git", "-C", str(self.root), "show", f"{self.ref}:{path}"],
            capture_output=True,
            check=True,
        )
        return shown.stdout

    def listdir(self, path: str) -> list[str]:
        prefix = path.rstrip("/") + "/"
        return sorted({f[len(prefix) :].split("/")[0] for f in self.files if f.startswith(prefix)})

    def write(self, path, data):  # pragma: no cover - never used
        raise RuntimeError("read-only")
