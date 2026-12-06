"""In-memory value kept a while (a source's whole catalog, read once for several jobs),
emptied with the other module caches when the process releases memory."""

import asyncio
import time
from collections.abc import Awaitable, Callable

from app.core import memory


class TtlCache[T]:
    def __init__(self, ttl: float) -> None:
        self.ttl = ttl
        self._entry: tuple[float, T] | None = None
        self._lock = asyncio.Lock()
        memory.releasable(self.clear)

    @property
    def value(self) -> T | None:
        """The value kept, however old; None when empty."""
        return None if self._entry is None else self._entry[1]

    def put(self, value: T) -> T:
        self._entry = (time.monotonic(), value)
        return value

    async def get(self, load: Callable[[], Awaitable[T]]) -> T:
        """The fresh value, else `load()`'s (one load at a time; a failed load keeps
        nothing and raises)."""
        async with self._lock:
            if self._entry is not None and time.monotonic() - self._entry[0] <= self.ttl:
                return self._entry[1]
            return self.put(await load())

    def clear(self) -> None:
        self._entry = None
