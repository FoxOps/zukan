"""Store normalized catalog data from game providers (idempotent upserts)."""

import asyncio
import logging
from collections.abc import Iterable, Sequence
from dataclasses import dataclass, replace
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import httpx
from sqlalchemy import and_, delete, exists, func, literal_column, or_, select, tuple_, update
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.progress import progress
from app.games.base import (
    CardData,
    CatalogBatch,
    GameProvider,
    PrintingData,
    PrintingMove,
    SetData,
    catalog_version,
    rarity_key,
)
from app.models import (
    BinderSet,
    Card,
    CardName,
    CardSet,
    CollectionItem,
    DeckCard,
    Game,
    Printing,
    StockTransaction,
)
from app.services import decks, layout, prices, translations
from app.services.names import update_sort_names

log = logging.getLogger(__name__)


@dataclass
class SyncReport:
    sets: int = 0
    cards: int = 0
    printings: int = 0
    names: int = 0
    prices: int = 0
    pruned_prices: int = 0
    # Cards left without printings (a printing moved to another card).
    pruned_cards: int = 0
    pruned_sets: int = 0
    # Latin names copied from a card sharing a non-Latin name (`translations`).
    translations: int = 0
    # Printings stored under other ids before, owned copies carried over (`moved`).
    moved: int = 0
    catalog_version: int = 1


# Stay well under PostgreSQL's 32767 bind parameters per statement.
_CHUNK = 1000


def _chunks[T](rows: Sequence[T], size: int = _CHUNK) -> Iterable[Sequence[T]]:
    for start in range(0, len(rows), size):
        yield rows[start : start + size]


def _merge_unique(*lists: list[str]) -> list[str]:
    return list(dict.fromkeys(item for values in lists for item in values))


def _array_union(column: str) -> Any:
    """SQL merging the stored array with the incoming one, keeping first-seen order."""
    return literal_column(
        f"ARRAY(SELECT x FROM unnest(printing.{column} || excluded.{column}) "
        "WITH ORDINALITY AS t(x, n) GROUP BY x ORDER BY min(n))"
    )


@dataclass
class _Card:
    data: CardData
    printings: list[tuple[PrintingData, bool]]  # (printing, partial)


def _dedupe_cards(cards: list[CardData]) -> list[_Card]:
    """One upsert statement cannot touch the same row twice, so merge duplicates first.

    Full data wins over partial data for card fields; the merged card stays partial only
    when every source was partial."""
    merged: dict[str, _Card] = {}
    for card in cards:
        printings = [(p, card.partial if p.partial is None else p.partial) for p in card.printings]
        existing = merged.get(card.external_id)
        if existing is None:
            data = replace(card, colors=list(card.colors), names=dict(card.names), printings=[])
            merged[card.external_id] = _Card(data, printings)
            continue
        existing.printings.extend(printings)
        names = {**card.names, **existing.data.names}
        if existing.data.partial and not card.partial:
            existing.data = replace(card, colors=list(card.colors), printings=[])
            names = {**existing.data.names, **names}
        existing.data.names = names
    return list(merged.values())


def _merge_printing(first: PrintingData, second: PrintingData) -> PrintingData:
    """Merge two descriptions of one printing; `first` wins on conflicting fields."""
    return replace(
        first,
        collector_number=first.collector_number or second.collector_number,
        rarity=first.rarity or second.rarity,
        artist=first.artist or second.artist,
        finishes=_merge_unique(first.finishes, second.finishes),
        languages=_merge_unique(first.languages, second.languages),
        images={**second.images, **first.images},
        attributes={**second.attributes, **first.attributes},
        names={**second.names, **first.names},
    )


def _dedupe_printings(
    printings: list[tuple[PrintingData, bool]],
) -> list[tuple[PrintingData, bool]]:
    merged: dict[tuple[str, str], tuple[PrintingData, bool]] = {}
    for printing, partial in printings:
        key = (printing.set_external_id, printing.external_id)
        if key not in merged:
            merged[key] = (printing, partial)
            continue
        existing, existing_partial = merged[key]
        if existing_partial and not partial:
            merged[key] = (_merge_printing(printing, existing), False)
        else:
            merged[key] = (_merge_printing(existing, printing), existing_partial and partial)
    return list(merged.values())


def _dedupe_shared_printings(
    rows: list[tuple[int, PrintingData, bool]],
) -> list[tuple[int, PrintingData, bool]]:
    """One printing claimed by several cards of a batch (sources disagreeing on its card,
    two cards of one number): keep one row, on the card of its full data, else the first."""
    merged: dict[tuple[str, str], tuple[int, PrintingData, bool]] = {}
    clashes: dict[tuple[str, str], set[int]] = {}
    for card_id, printing, partial in rows:
        key = (printing.set_external_id, printing.external_id)
        if key not in merged:
            merged[key] = (card_id, printing, partial)
            continue
        kept_id, kept, kept_partial = merged[key]
        if kept_id != card_id:
            clashes.setdefault(key, {kept_id}).add(card_id)
        if kept_partial and not partial:
            merged[key] = (card_id, _merge_printing(printing, kept), False)
        else:
            merged[key] = (kept_id, _merge_printing(kept, printing), kept_partial and partial)
    if clashes:
        log.warning(
            "%d printings claimed by several cards, merged (set, number: card ids): %s",
            len(clashes),
            "; ".join(f"{s}, {n}: {sorted(ids)}" for (s, n), ids in list(clashes.items())[:20]),
        )
    return list(merged.values())


def _merge_attributes(first: str, second: str) -> str:
    """`first || second` (second wins), market ids merged key by key so a source that
    knows only some markets keeps the others'."""
    markets = (
        f"coalesce({first} -> 'market_ids', '{{}}'::jsonb) || "
        f"coalesce({second} -> 'market_ids', '{{}}'::jsonb)"
    )
    return (
        f"CASE WHEN {first} ? 'market_ids' OR {second} ? 'market_ids' "
        f"THEN {first} || {second} || jsonb_build_object('market_ids', {markets}) "
        f"ELSE {first} || {second} END"
    )


def _kept_image_paths(urls: str) -> str:
    """Cached images (and refused downloads) whose URL did not change: an image whose
    source moved is downloaded again."""
    return (
        "(SELECT coalesce(jsonb_object_agg(e.key, e.value), '{}'::jsonb) "
        "FROM jsonb_each(printing.image_paths) AS e "
        f"WHERE ({urls}) ->> e.key IS NOT DISTINCT FROM printing.image_urls ->> e.key)"
    )


# Image URLs are per language: any source giving one has the latest (secondary sources
# only send languages without one).
_URLS = "printing.image_urls || excluded.image_urls"
# On conflict, full data replaces stored fields while partial data only fills gaps.
_PRINTING_FULL = {
    "card_id": "excluded.card_id",
    "collector_number": "excluded.collector_number",
    "rarity": "excluded.rarity",
    "artist": "excluded.artist",
    "image_urls": _URLS,
    "image_paths": _kept_image_paths(_URLS),
    "attributes": _merge_attributes("printing.attributes", "excluded.attributes"),
}
_PRINTING_PARTIAL = {
    "collector_number": "coalesce(printing.collector_number, excluded.collector_number)",
    "rarity": "coalesce(printing.rarity, excluded.rarity)",
    "artist": "coalesce(printing.artist, excluded.artist)",
    "image_urls": _URLS,
    "image_paths": _kept_image_paths(_URLS),
    "attributes": _merge_attributes("excluded.attributes", "printing.attributes"),
}


class CatalogWriter:
    def __init__(self, session: AsyncSession, game_id: str, mark_seen: bool = True):
        self.session = session
        self.game_id = game_id
        # Secondary sources fill gaps but do not count as the primary source seeing a
        # card (stale data detection).
        self.mark_seen = mark_seen
        self.set_ids: dict[str, int] = {}
        self.report = SyncReport()

    async def load_sets(self) -> None:
        """Know the game's stored sets, for batches that only bring cards."""
        rows = await self.session.execute(
            select(CardSet.id, CardSet.external_id).where(CardSet.game_id == self.game_id)
        )
        self.set_ids |= {external_id: set_id for set_id, external_id in rows}

    async def write_cards(self, cards: list[CardData]) -> None:
        """Cards of already stored sets, without prices."""
        await self._upsert_cards(_dedupe_cards(cards))

    async def write(self, batch: CatalogBatch) -> None:
        await self._upsert_sets(batch.sets)
        ids = await self._upsert_cards(_dedupe_cards(batch.cards))
        if batch.prices:
            # Prices refer to printings of the same batch.
            self.report.prices += await prices.store_quotes(
                self.session, batch.prices, prices.today(), ids
            )
        if batch.moved:
            await self._move_printings(batch.moved)

    async def _printing_ids(self, keys: Sequence[tuple[str, str]]) -> dict[tuple[str, str], int]:
        rows = await self.session.execute(
            select(Printing.id, CardSet.external_id, Printing.external_id)
            .join(CardSet)
            .where(
                CardSet.game_id == self.game_id,
                tuple_(CardSet.external_id, Printing.external_id).in_(keys),
            )
        )
        return {(set_ext, ext): pid for pid, set_ext, ext in rows}

    async def _move_printings(self, moves: list[PrintingMove]) -> None:
        """Carry owned copies of printings stored under old ids over to their new
        printing, then delete the old printings (names and prices go with them)."""
        for chunk in _chunks(moves):
            old = await self._printing_ids(
                [(m.set_external_id, m.printing_external_id) for m in chunk]
            )
            if not old:
                continue
            new = await self._printing_ids(
                [(m.to_set_external_id, m.to_printing_external_id) for m in chunk]
            )
            gone: list[int] = []
            for m in chunk:
                from_id = old.get((m.set_external_id, m.printing_external_id))
                to_id = new.get((m.to_set_external_id, m.to_printing_external_id))
                if from_id is None or to_id is None or from_id == to_id:
                    continue
                await self._move_items(from_id, to_id)
                gone.append(from_id)
            if gone:
                await self.session.execute(delete(Printing).where(Printing.id.in_(gone)))
                self.report.moved += len(gone)

    async def _move_items(self, from_id: int, to_id: int) -> None:
        await decks.move_lines(self.session, from_id, to_id)
        items = list(
            await self.session.scalars(
                select(CollectionItem).where(CollectionItem.printing_id == from_id)
            )
        )
        targets = (
            {
                (i.user_id, i.finish, i.condition, i.language): i
                for i in await self.session.scalars(
                    select(CollectionItem).where(CollectionItem.printing_id == to_id)
                )
            }
            if items
            else {}
        )
        for item in items:
            same = targets.get((item.user_id, item.finish, item.condition, item.language))
            if same is None:
                item.printing_id = to_id
                continue
            # The user already has that copy on the new printing: one line, its history
            # kept.
            same.quantity += item.quantity
            same.manual_price = same.manual_price or item.manual_price
            same.notes = same.notes or item.notes
            await self.session.execute(
                update(StockTransaction)
                .where(StockTransaction.item_id == item.id)
                .values(item_id=same.id)
            )
            await decks.move_allocations(self.session, item.id, same.id)
            await self.session.delete(item)
        await self.session.flush()

    async def _upsert_sets(self, sets: list[SetData]) -> None:
        unique = list({s.external_id: s for s in sets}.values())
        for chunk in _chunks(unique):
            stmt = insert(CardSet).values(
                [
                    {
                        "game_id": self.game_id,
                        "external_id": s.external_id,
                        "code": s.code,
                        "name": s.name,
                        "lang": s.lang,
                        "release_date": s.release_date,
                        "total": s.total,
                        "icon_url": s.icon_url,
                    }
                    for s in chunk
                ]
            )
            stmt = stmt.on_conflict_do_update(
                index_elements=[CardSet.game_id, CardSet.external_id],
                set_={
                    col: stmt.excluded[col]
                    for col in ("code", "name", "lang", "release_date", "total", "icon_url")
                },
            ).returning(CardSet.id, CardSet.external_id)
            for set_id, external_id in await self.session.execute(stmt):
                self.set_ids[external_id] = set_id
        self.report.sets += len(unique)

    async def _upsert_card_rows(self, cards: list[CardData], partial: bool) -> dict[str, int]:
        ids: dict[str, int] = {}
        for chunk in _chunks(cards):
            stmt = insert(Card).values(
                [
                    {
                        "game_id": self.game_id,
                        "external_id": c.external_id,
                        "name": c.name,
                        "colors": c.colors,
                        "attributes": c.attributes,
                    }
                    for c in chunk
                ]
            )
            # Partial data only marks the card as seen; the update also makes RETURNING
            # yield ids of existing cards.
            set_ = {"last_seen_at": func.now() if self.mark_seen else Card.last_seen_at}
            if not partial:
                set_ |= {col: stmt.excluded[col] for col in ("name", "colors", "attributes")}
            stmt = stmt.on_conflict_do_update(
                index_elements=[Card.game_id, Card.external_id], set_=set_
            ).returning(Card.id, Card.external_id)
            ids.update({ext: cid for cid, ext in await self.session.execute(stmt)})
        return ids

    async def _upsert_cards(self, cards: list[_Card]) -> prices.PrintingIds:
        """Store cards and their printings, return printing ids by external ids."""
        full = [c.data for c in cards if not c.data.partial]
        partial = [c.data for c in cards if c.data.partial]
        card_ids = await self._upsert_card_rows(full, partial=False)
        card_ids |= await self._upsert_card_rows(partial, partial=True)
        self.report.cards += len(cards)

        names: list[dict[str, Any]] = []
        # Names from full data replace the stored ones of the same card or printing and
        # language (corrected at the source).
        replacing: list[dict[str, Any]] = []
        stored: prices.PrintingIds = {}
        printing_rows: list[tuple[int, PrintingData, bool]] = []
        for card in cards:
            card_id = card_ids[card.data.external_id]
            card_names = [
                {"card_id": card_id, "printing_id": None, "lang": lang, "name": name}
                for lang, name in card.data.names.items()
            ]
            names += card_names
            if not card.data.partial:
                replacing += card_names
            for printing, partial in _dedupe_printings(card.printings):
                printing_rows.append((card_id, printing, partial))
        printing_rows = _dedupe_shared_printings(printing_rows)

        printing_ids = await self._upsert_printings(
            [(cid, p) for cid, p, partial in printing_rows if not partial], _PRINTING_FULL
        )
        printing_ids |= await self._upsert_printings(
            [(cid, p) for cid, p, partial in printing_rows if partial], _PRINTING_PARTIAL
        )
        self.report.printings += len(printing_rows)
        for card_id, printing, partial in printing_rows:
            printing_id = printing_ids[
                (self.set_ids[printing.set_external_id], printing.external_id)
            ]
            stored[(printing.set_external_id, printing.external_id)] = printing_id
            printing_names = [
                {"card_id": card_id, "printing_id": printing_id, "lang": lang, "name": name}
                for lang, name in printing.names.items()
            ]
            names += printing_names
            if not partial:
                replacing += printing_names
        await self._drop_replaced_names(replacing)
        await self._insert_names(names)
        await update_sort_names(self.session, card_ids=card_ids.values())
        return stored

    async def _upsert_printings(
        self, rows: list[tuple[int, PrintingData]], on_conflict: dict[str, str]
    ) -> dict[tuple[int, str], int]:
        ids: dict[tuple[int, str], int] = {}
        for chunk in _chunks(rows):
            values = []
            for card_id, p in chunk:
                if p.set_external_id not in self.set_ids:
                    raise ValueError(
                        f"Printing {p.external_id} references unknown set {p.set_external_id!r}"
                    )
                values.append(
                    {
                        "card_id": card_id,
                        "set_id": self.set_ids[p.set_external_id],
                        "external_id": p.external_id,
                        "collector_number": p.collector_number,
                        "rarity": p.rarity,
                        "artist": p.artist,
                        "finishes": p.finishes,
                        "languages": p.languages,
                        "image_urls": p.images,
                        "attributes": p.attributes,
                    }
                )
            stmt = insert(Printing).values(values)
            stmt = stmt.on_conflict_do_update(
                index_elements=[Printing.set_id, Printing.external_id],
                set_={
                    "finishes": _array_union("finishes"),
                    "languages": _array_union("languages"),
                    "last_seen_at": func.now() if self.mark_seen else Printing.last_seen_at,
                    **{col: literal_column(sql) for col, sql in on_conflict.items()},
                },
            ).returning(Printing.id, Printing.set_id, Printing.external_id)
            ids.update(
                {(set_id, ext): pid for pid, set_id, ext in await self.session.execute(stmt)}
            )
        return ids

    async def _drop_replaced_names(self, names: list[dict[str, Any]]) -> None:
        """Delete stored names of the same (card, printing, language) with another text."""
        printing = func.coalesce(CardName.printing_id, 0)
        for chunk in _chunks(names):
            keys = [(n["card_id"], n["printing_id"] or 0, n["lang"]) for n in chunk]
            await self.session.execute(
                delete(CardName).where(
                    and_(
                        tuple_(CardName.card_id, printing, CardName.lang).in_(keys),
                        tuple_(CardName.card_id, printing, CardName.lang, CardName.name).not_in(
                            [(*key, n["name"]) for key, n in zip(keys, chunk, strict=True)]
                        ),
                    )
                )
            )

    async def _insert_names(self, names: list[dict[str, Any]]) -> None:
        for chunk in _chunks(names):
            await self.session.execute(insert(CardName).values(chunk).on_conflict_do_nothing())
        self.report.names += len(names)


async def sync_catalog(
    session: AsyncSession, provider: GameProvider, http: httpx.AsyncClient
) -> SyncReport:
    """Fetch and store the provider catalog, committing after each batch."""
    writer = CatalogWriter(session, provider.id)
    started = await session.scalar(select(func.now()))
    await session.commit()
    async for batch in provider.fetch_catalog(http):
        await writer.write(batch)
        await session.commit()
        await progress()
    writer.report.moved += await adopt_orphans(session, provider, started)
    if writer.report.prices:
        writer.report.pruned_prices = await prices.prune_history(session, provider.id)
    pruned = await session.execute(
        delete(Card).where(
            Card.game_id == provider.id,
            ~exists().where(Printing.card_id == Card.id),
            # Cards in decks stay; the sync fills them again (same source id).
            ~exists().where(DeckCard.card_id == Card.id),
        )
    )
    writer.report.pruned_cards = pruned.rowcount
    # Sets a source lists without any card (TCGdex's mainland Chinese ones); sets users
    # follow in a binder stay.
    empty = await session.execute(
        delete(CardSet).where(
            CardSet.game_id == provider.id,
            ~exists().where(Printing.set_id == CardSet.id),
            ~exists().where(BinderSet.set_id == CardSet.id),
        )
    )
    writer.report.pruned_sets = empty.rowcount
    writer.report.translations = await translations.fill_translations(session, provider.id)
    await update_sort_names(session, provider.id)
    writer.report.catalog_version = catalog_version(provider)
    await session.execute(
        update(Game).where(Game.id == provider.id).values(last_catalog_sync=datetime.now(UTC))
    )
    await session.commit()
    return writer.report


async def adopt_orphans(session: AsyncSession, provider: GameProvider, started: datetime) -> int:
    """Owned printings this sync did not see, whose set code and collector number (and
    rarity, for games with a printing per rarity) one seen printing has: stored under
    other ids before (a split of games guessed them, a source renamed them). Their copies
    move to it and the old printing goes. Returns how many moved."""
    owned = exists().where(CollectionItem.printing_id == Printing.id)
    orphans = (
        await session.execute(
            select(Printing.id, CardSet.code, Printing.collector_number, Printing.rarity)
            .join(CardSet)
            .where(
                CardSet.game_id == provider.id,
                owned,
                Printing.collector_number.is_not(None),
                or_(Printing.last_seen_at.is_(None), Printing.last_seen_at < started),
            )
        )
    ).all()
    by_rarity = getattr(provider, "rarity_in_printing", False)
    writer = CatalogWriter(session, provider.id)
    moved = 0
    for printing_id, code, number, rarity in orphans:
        candidates = (
            await session.execute(
                select(Printing.id, Printing.rarity)
                .join(CardSet)
                .where(
                    CardSet.game_id == provider.id,
                    func.lower(CardSet.code) == code.casefold(),
                    func.upper(Printing.collector_number) == number.upper(),
                    Printing.last_seen_at >= started,
                )
            )
        ).all()
        if by_rarity:
            candidates = [
                c for c in candidates if rarity_key(c.rarity or "") == rarity_key(rarity or "")
            ]
        if len(candidates) != 1:
            continue
        await writer._move_items(printing_id, candidates[0].id)
        await session.execute(delete(Printing).where(Printing.id == printing_id))
        moved += 1
    await session.commit()
    return moved


@dataclass
class ResetReport:
    printings: int = 0
    cards: int = 0
    sets: int = 0
    # Printings kept because someone owns them (with their card and set).
    kept: int = 0


def _remove_image_files(
    root: Path, game_id: str, kept_printings: set[int], kept_sets: set[int]
) -> None:
    """Cached card images (`<game>/cards/<set>/<printing>-<lang>.<ext>`) and set icons
    (`<game>/sets/<set>.<ext>`) of removed printings and sets."""
    cards = layout.game_folder(root, game_id, layout.CARDS)
    for path in cards.glob("*/*") if cards.is_dir() else []:
        printing = path.name.split("-", 1)[0]
        if printing.isdigit() and int(printing) not in kept_printings:
            path.unlink(missing_ok=True)
    sets = layout.game_folder(root, game_id, layout.SETS)
    for path in sets.glob("*") if sets.is_dir() else []:
        if path.stem.isdigit() and int(path.stem) not in kept_sets:
            path.unlink(missing_ok=True)


async def reset_catalog(session: AsyncSession, game_id: str) -> ResetReport:
    """Delete the game's catalog (names, prices, cross-check differences and cached
    images go with it) except the printings in collections and the sets followed in
    binders, to sync it again from scratch: the sync fills the kept sets again (same
    source id). Committed."""
    from app.models import CatalogDiscrepancy, CollectionItem
    from app.services.images import image_root

    report = ResetReport()
    in_game = select(Printing.id).join(CardSet).where(CardSet.game_id == game_id)
    owned = select(CollectionItem.printing_id).where(CollectionItem.printing_id.in_(in_game))
    # Printings deck lines ask for are kept too.
    owned = owned.union(select(DeckCard.printing_id).where(DeckCard.printing_id.in_(in_game)))
    await session.execute(delete(CatalogDiscrepancy).where(CatalogDiscrepancy.game_id == game_id))
    removed = await session.execute(
        delete(Printing).where(Printing.id.in_(in_game), Printing.id.not_in(owned))
    )
    report.printings = removed.rowcount
    removed = await session.execute(
        delete(Card).where(
            Card.game_id == game_id,
            ~exists().where(Printing.card_id == Card.id),
            ~exists().where(DeckCard.card_id == Card.id),
        )
    )
    report.cards = removed.rowcount
    removed = await session.execute(
        delete(CardSet).where(
            CardSet.game_id == game_id,
            ~exists().where(Printing.set_id == CardSet.id),
            ~exists().where(BinderSet.set_id == CardSet.id),
        )
    )
    report.sets = removed.rowcount
    kept = set(await session.scalars(in_game))
    report.kept = len(kept)
    kept_sets = set(await session.scalars(select(CardSet.id).where(CardSet.game_id == game_id)))
    await session.execute(update(Game).where(Game.id == game_id).values(last_catalog_sync=None))
    await session.commit()
    await asyncio.to_thread(_remove_image_files, image_root(), game_id, kept, kept_sets)
    return report
