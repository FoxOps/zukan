"""Reading a Tolgee export (zip) safely: in memory only, nothing is extracted to disk;
member names, count and sizes are checked, and every file must be a flat JSON object of
texts."""

from __future__ import annotations

import io
import json
import re
import zipfile

MAX_MEMBERS = 1000
MAX_TOTAL = 50 * 1024 * 1024
MAX_RATIO = 200
_NAME = re.compile(r"[A-Za-z0-9_.+-]+")


class ArchiveError(ValueError):
    pass


def safe_name(name: str) -> str:
    """The member path, refused if it could leave a folder or is unusual."""
    if "\\" in name or "\0" in name or name.startswith("/") or re.match(r"^[A-Za-z]:", name):
        raise ArchiveError(f"unsafe file name in the export: {name!r}")
    parts = name.split("/")
    if any(p in ("", ".", "..") or not _NAME.fullmatch(p) for p in parts):
        raise ArchiveError(f"unsafe file name in the export: {name!r}")
    return name


def read_export(data: bytes) -> dict[str, dict[str, str]]:
    """{language tag: {key: ICU text}} from an export with files `<tag>.json`."""
    if not data.startswith(b"PK"):
        # A single file (zip=false or one language): not expected, refused.
        raise ArchiveError("the export is not a zip archive")
    try:
        archive = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile as error:
        raise ArchiveError(f"malformed export archive: {error}") from None
    members = [m for m in archive.infolist() if not m.is_dir()]
    if len(members) > MAX_MEMBERS:
        raise ArchiveError(f"the export has too many files ({len(members)})")
    total = 0
    out: dict[str, dict[str, str]] = {}
    for member in members:
        name = safe_name(member.filename)
        total += member.file_size
        if total > MAX_TOTAL:
            raise ArchiveError("the export is too large")
        if member.compress_size and member.file_size / member.compress_size > MAX_RATIO:
            raise ArchiveError(f"suspicious compression ratio for {name!r}")
        if not name.endswith(".json") or "/" in name:
            raise ArchiveError(f"unexpected file in the export: {name!r}")
        lang = name[: -len(".json")]
        try:
            with archive.open(member) as handle:
                raw = handle.read(MAX_TOTAL + 1)
        except (zipfile.BadZipFile, OSError, RuntimeError) as error:
            raise ArchiveError(f"cannot read {name!r} from the export: {error}") from None
        if len(raw) > member.file_size or len(raw) > MAX_TOTAL:
            raise ArchiveError(f"{name!r} is larger than announced")
        try:
            content = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as error:
            raise ArchiveError(f"{name!r} is not valid JSON: {error}") from None
        if not isinstance(content, dict):
            raise ArchiveError(f"{name!r} is not a JSON object")
        for key, value in content.items():
            if not isinstance(value, str):
                raise ArchiveError(
                    f'{name!r}: {key!r} is not a text (the export must be flat: structureDelimiter "")'
                )
        if lang in out:
            raise ArchiveError(f"{lang!r} twice in the export")
        out[lang] = content
    return out
