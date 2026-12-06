"""API TCG (https://apitcg.com): TCGplayer-based card data (ids, pictures, artists,
rarities, rules text) of many games.

Key `TCG_APITOKEN_GAMES_APITCG` (header `x-api-key`), skipped without one. Free tier:
1000 requests a month (100 cards a page), so it runs last, after every other source, and
keeps to `TCG_APITCG_MONTHLY_REQUESTS` (900): only sets still holding gaps, the most
incomplete first.
"""

import logging
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.core.budget import RequestBudget
from app.core.config import api_token, get_settings
from app.core.text import plain_text
from app.core.values import parse_date
from app.games.base import CatalogIndex, SecondaryBatch
from app.sources.base import (
    BoundSource,
    ExternalPrinting,
    ExternalSet,
    check_gap_sets,
    game_key,
    sets_with_gaps,
    unchecked,
)

log = logging.getLogger(__name__)

BASE_URL = "https://api.apitcg.com/api"
PAGE_SIZE = 100
# Their slug of each game we have.
GAMES = {"mtg": "magic", "pokemon": "pokemon", "riftbound": "riftbound"}
# Every game they have (for future games: map our id to one of these in GAMES, or set
# the provider's `source_keys`):
# cardfight-vanguard, digimon, dragon-ball-super-fusion-world, dragon-ball-super-masters,
# flesh-and-blood, gundam, hololive, lorcana, magic, mitos-y-leyendas, one-piece, pokemon,
# riftbound, star-wars-unlimited, union-arena, yugioh.


def token() -> str | None:
    return api_token("GAMES", "APITCG")


def parse_set(raw: dict[str, Any]) -> ExternalSet:
    return ExternalSet(
        key=raw["_id"],
        name=raw["name"],
        codes=[raw["code"]] if raw.get("code") else [],
        release_date=parse_date(raw.get("release_date")),
    )


def parse_product(raw: dict[str, Any]) -> ExternalPrinting:
    attributes = raw.get("attributes") or {}
    tcgplayer = (raw.get("markets") or {}).get("tcgplayer") or {}
    images = raw.get("images") or [{}]
    return ExternalPrinting(
        number=attributes.get("Number") or raw.get("code"),
        name=raw["name"],
        rarity=attributes.get("Rarity"),
        artist=attributes.get("Artist"),
        image=images[0].get("large") if images else None,
        tcgplayer_id=str(tcgplayer["id"]) if tcgplayer.get("id") else None,
        text=plain_text(attributes.get("Description") or attributes.get("OracleText")),
        versions=[
            v["subTypeName"] for v in tcgplayer.get("printings") or [] if v.get("subTypeName")
        ],
    )


class ApiTcgSource:
    id = "apitcg"
    name = "API TCG (apitcg.com)"
    order = 30
    games = GAMES

    def for_game(self, game_id: str) -> BoundSource | None:
        if game_key(self, game_id) is None or not token():
            return None
        return BoundSource(self.id, self.name, game_id, self.run)

    async def _pages(
        self, http: httpx.AsyncClient, budget: RequestBudget, url: str, **params: Any
    ) -> AsyncIterator[list[dict[str, Any]]]:
        page, seen = 1, 0
        while True:
            response = await budget.get(
                http,
                url,
                params={**params, "page": page, "limit": PAGE_SIZE},
                headers={"x-api-key": token() or ""},
            )
            body = response.json()
            items = body.get("data") or []
            seen += len(items)
            yield items
            if not items or seen >= body.get("total", 0):
                return
            page += 1

    async def run(
        self, http: httpx.AsyncClient, index: CatalogIndex, game_id: str
    ) -> AsyncIterator[SecondaryBatch]:
        # Sets this source found nothing more for lately are left out.
        gaps = await unchecked(self.id, game_id, sets_with_gaps(index))
        if not gaps:
            return
        slug = game_key(self, game_id)
        budget = RequestBudget(self.id, "month", get_settings().apitcg_monthly_requests, 60)

        async def read_sets() -> list[ExternalSet]:
            pages = self._pages(http, budget, f"{BASE_URL}/{slug}/sets")
            return [parse_set(raw) async for page in pages for raw in page]

        async def read_cards(key: Any) -> list[ExternalPrinting]:
            pages = self._pages(
                http, budget, f"{BASE_URL}/products", tcg=slug, set=key, type="card"
            )
            return [parse_product(raw) async for page in pages for raw in page]

        async for batch in check_gap_sets(
            self.id, "apitcg", game_id, index, gaps, read_sets, read_cards, "next month"
        ):
            yield batch


source = ApiTcgSource()
