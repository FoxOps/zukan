"""Downloads both Yu-Gi-Oh! games read (YGOPRODeck's cards, YGOJSON), kept an hour so a
worker syncing the TCG then the OCG catalog fetches each once."""

import logging
from typing import Any

import httpx

from app.core.cache import TtlCache
from app.games.yugioh import ygojson, ygoprodeck
from app.games.yugioh.ygojson import YgoJson

log = logging.getLogger(__name__)

TTL = 3600
_CARDS: TtlCache[list[dict[str, Any]]] = TtlCache(TTL)
_YGOJSON: TtlCache[YgoJson | None] = TtlCache(TTL)


async def cards(http: httpx.AsyncClient) -> list[dict[str, Any]]:
    """YGOPRODeck's card list (every TCG card, with its OCG password and Konami id)."""
    return await _CARDS.get(lambda: ygoprodeck.cards(http))


async def ygojson_data(http: httpx.AsyncClient) -> YgoJson | None:
    """YGOJSON's data, None while it cannot be read (asked again at the next sync)."""
    try:
        return await _YGOJSON.get(lambda: ygojson.fetch(http))
    except (httpx.HTTPError, OSError, ValueError) as exc:
        log.warning("YGOJSON unavailable: %s", exc)
        return None


def clear() -> None:
    _CARDS.clear()
    _YGOJSON.clear()
