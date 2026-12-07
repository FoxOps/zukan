"""Minimal Tolgee REST client (standard library only) for project API keys.

Requests are spaced out, retried on rate limits (429, `retryAfter` in milliseconds in
the body), busy server (503, `Retry-After`), other 5xx and network errors, with a
timeout. The API key is sent in the X-API-Key header and never printed.
"""

from __future__ import annotations

import json
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass

TIMEOUT = 30
MAX_ATTEMPTS = 5
MAX_WAIT = 60.0
MIN_INTERVAL = 0.25  # at most ~4 requests a second (Tolgee blocks after repeated 429s)
MAX_RESPONSE = 64 * 1024 * 1024
PAGE_SIZE = 250


class ApiError(Exception):
    """Tolgee answered with an error, or could not be reached (exit code 4)."""

    def __init__(self, message: str, status: int | None = None, code: str | None = None):
        super().__init__(message)
        self.status = status
        self.code = code


class AuthError(ApiError):
    pass


@dataclass
class Response:
    status: int
    headers: dict[str, str]
    body: bytes

    def json(self):
        try:
            return json.loads(self.body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise ApiError(
                f"Tolgee sent an invalid JSON answer (HTTP {self.status})", self.status
            ) from None


Transport = Callable[[str, str, dict[str, str], bytes | None, float], Response]


def urllib_transport(
    method: str, url: str, headers: dict[str, str], body: bytes | None, timeout: float
) -> Response:
    request = urllib.request.Request(url, data=body, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as answer:  # noqa: S310 - https checked
            data = answer.read(MAX_RESPONSE + 1)
            return Response(answer.status, {k.lower(): v for k, v in answer.headers.items()}, data)
    except urllib.error.HTTPError as error:
        data = error.read(MAX_RESPONSE + 1) if error.fp else b""
        return Response(error.code, {k.lower(): v for k, v in (error.headers or {}).items()}, data)


SCOPES_HINT = {
    "read": "translations.view",
    "write": "keys.view, keys.create, translations.view, translations.edit, translations.state-edit",
}


class Tolgee:
    def __init__(
        self,
        url: str,
        project_id: int,
        api_key: str,
        transport: Transport = urllib_transport,
        sleep: Callable[[float], None] | None = None,
        clock: Callable[[], float] = time.monotonic,
        access: str = "read",
    ):
        parsed = urllib.parse.urlparse(url)
        local = parsed.hostname in ("localhost", "127.0.0.1", "::1")
        if parsed.scheme != "https" and not (parsed.scheme == "http" and local):
            raise ApiError(f"TOLGEE_API_URL must use https (got {url!r})")
        self.base = f"{url.rstrip('/')}/v2/projects/{project_id}"
        self.project_id = project_id
        self._key = api_key
        self.transport = transport
        self.sleep = sleep or (lambda seconds: time.sleep(seconds))
        self.clock = clock
        self.access = access
        self._last = -MIN_INTERVAL
        self.requests = 0

    def __repr__(self) -> str:  # never show the key
        return f"Tolgee(project={self.project_id})"

    # --- transport ---------------------------------------------------------------------

    def request(
        self,
        method: str,
        path: str,
        query: list[tuple[str, str]] | None = None,
        body=None,
        ok=(200, 201),
    ) -> Response:
        url = self.base + path + ("?" + urllib.parse.urlencode(query) if query else "")
        headers = {
            "X-API-Key": self._key,
            "Accept": "application/json, application/zip, */*",
            "User-Agent": "zukan-translations-sync",
        }
        data = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        delay = 1.0
        for attempt in range(1, MAX_ATTEMPTS + 1):
            wait = MIN_INTERVAL - (self.clock() - self._last)
            if wait > 0:
                self.sleep(wait)
            self._last = self.clock()
            self.requests += 1
            try:
                answer = self.transport(method, url, headers, data, TIMEOUT)
            except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as error:
                if attempt == MAX_ATTEMPTS:
                    raise ApiError(
                        f"cannot reach Tolgee ({method} {path}): {_reason(error)}"
                    ) from None
                self.sleep(delay)
                delay = min(delay * 2, MAX_WAIT)
                continue
            if len(answer.body) > MAX_RESPONSE:
                raise ApiError(f"Tolgee answer too large ({method} {path})")
            if answer.status in ok:
                return answer
            retry = self._retry_after(answer, delay)
            if retry is not None and attempt < MAX_ATTEMPTS:
                self.sleep(retry)
                delay = min(delay * 2, MAX_WAIT)
                continue
            raise self._error(method, path, answer)
        raise ApiError(f"Tolgee kept failing ({method} {path})")  # pragma: no cover

    @staticmethod
    def _retry_after(answer: Response, delay: float) -> float | None:
        if answer.status == 429:
            try:
                millis = float(json.loads(answer.body or b"{}").get("retryAfter", 0))
            except (ValueError, AttributeError, json.JSONDecodeError):
                millis = 0
            return min(max(millis / 1000, delay), MAX_WAIT)
        if answer.status == 503:
            try:
                return min(float(answer.headers.get("retry-after", delay)), MAX_WAIT)
            except ValueError:
                return delay
        if answer.status in (500, 502, 504):
            return delay
        return None

    def _error(self, method: str, path: str, answer: Response) -> ApiError:
        code = message = None
        try:
            data = json.loads(answer.body or b"{}")
            if isinstance(data, dict):
                code = data.get("code") or data.get("message")
                message = data.get("message") or data.get("code")
                params = data.get("params")
                if params:
                    message = f"{message} {params}"
        except (ValueError, json.JSONDecodeError):
            pass
        where = f"{method} {path}"
        if answer.status == 401:
            return AuthError(
                f"Tolgee refused the API key ({where}): check that the secret holds a valid project API key of project {self.project_id}",
                401,
                code,
            )
        if answer.status == 403:
            return AuthError(
                f"the API key may not do this ({where}, {message or 'forbidden'}): it needs the scopes {SCOPES_HINT[self.access]}",
                403,
                code,
            )
        if answer.status == 404:
            return ApiError(
                f"not found ({where}): is {self.project_id} the right project id?", 404, code
            )
        if answer.status == 429:
            return ApiError(
                f"Tolgee rate limit still reached after {MAX_ATTEMPTS} attempts ({where}); try again later",
                429,
                code,
            )
        return ApiError(
            f"Tolgee error HTTP {answer.status} ({where}): {message or 'no details'}",
            answer.status,
            code,
        )

    # --- endpoints ---------------------------------------------------------------------

    def project(self) -> dict:
        return self.request("GET", "").json()

    def languages(self) -> list[dict]:
        out, page = [], 0
        while True:
            data = self.request("GET", "/languages", [("page", str(page)), ("size", "100")]).json()
            out += (data.get("_embedded") or {}).get("languages") or []
            info = data.get("page") or {}
            page += 1
            if page >= int(info.get("totalPages") or 1) or page > 50:
                return out

    def translations(self, languages: list[str]) -> list[dict]:
        """Every key with its translations in `languages` (cursor paging)."""
        keys: list[dict] = []
        cursor = None
        seen = set()
        for _ in range(10_000):
            query = [("size", str(PAGE_SIZE)), ("sort", "keyId")] + [
                ("languages", lang) for lang in languages
            ]
            if cursor:
                query.append(("cursor", cursor))
            data = self.request("GET", "/translations", query).json()
            page = (data.get("_embedded") or {}).get("keys") or []
            if not isinstance(page, list):
                raise ApiError("unexpected answer to GET /translations")
            keys += page
            cursor = data.get("nextCursor")
            if not page or not cursor or cursor in seen:
                return keys
            seen.add(cursor)
        raise ApiError("too many pages of translations")

    def create_key(self, body: dict) -> dict | None:
        """Create a key; None when it exists already (a retried request may have worked)."""
        try:
            return self.request("POST", "/keys", body=body).json()
        except ApiError as error:
            if error.status in (400, 409) and error.code == "key_exists":
                return None
            raise

    def set_translations(self, key: str, namespace: str, translations: dict[str, str]) -> dict:
        body = {"key": key, "translations": translations, "languagesToReturn": list(translations)}
        if namespace:
            body["namespace"] = namespace
        return self.request("PUT", "/translations", body=body).json()

    def set_state(self, translation_id: int, state: str) -> None:
        self.request("PUT", f"/translations/{int(translation_id)}/set-state/{state}")

    def auto_translation_settings(self) -> list[dict]:
        data = self.request("GET", "/per-language-auto-translation-settings").json()
        if isinstance(data, dict):
            data = (data.get("_embedded") or {}).get("configs") or []
        return data if isinstance(data, list) else []

    def export(self, body: dict) -> bytes | None:
        """The exported file (zip), or None when nothing matches the filters."""
        try:
            return self.request("POST", "/export", body=body).body
        except ApiError as error:
            if error.status == 400 and error.code == "no_exported_result":
                return None
            raise


def _reason(error: BaseException) -> str:
    reason = getattr(error, "reason", None)
    return str(reason or error) or error.__class__.__name__
