from datetime import date
from decimal import Decimal

import pytest

from app.core import memory
from app.core.cache import TtlCache
from app.core.values import parse_date, to_price


@pytest.mark.parametrize(
    ("value", "expected"),
    [
        ("2024-05-31", date(2024, 5, 31)),
        ("2024-05-31T10:00:00Z", date(2024, 5, 31)),
        ("2024-05-31T10:00:00.000+02:00", date(2024, 5, 31)),
        ("2024-05-31 10:00:00", date(2024, 5, 31)),
        ("2024-05-31T10:00:00.123456789Z", date(2024, 5, 31)),
        ("", None),
        (None, None),
        ("soon", None),
        ("2024-13-01", None),
    ],
)
def test_parse_date(value, expected):
    assert parse_date(value) == expected


@pytest.mark.parametrize(
    ("value", "expected"),
    [
        (1.5, Decimal("1.5")),
        ("0.25", Decimal("0.25")),
        ({"amount": 3}, Decimal(3)),
        (0, None),
        ("-1", None),
        ("n/a", None),
        ("NaN", None),
        ("Infinity", None),
        (None, None),
        ({"currency": "EUR"}, None),
        (True, None),
    ],
)
def test_to_price(value, expected):
    assert to_price(value) == expected


async def test_ttl_cache_loads_once_and_reloads_when_old():
    cache: TtlCache[int] = TtlCache(3600)
    calls = 0

    async def load() -> int:
        nonlocal calls
        calls += 1
        return calls

    assert await cache.get(load) == 1
    assert await cache.get(load) == 1
    cache.ttl = -1
    assert await cache.get(load) == 2
    assert cache.value == 2


async def test_ttl_cache_keeps_nothing_on_failure_and_is_released():
    cache: TtlCache[str] = TtlCache(3600)

    async def fail() -> str:
        raise ValueError("down")

    with pytest.raises(ValueError):
        await cache.get(fail)
    assert cache.value is None
    cache.put("kept")
    memory.release()
    assert cache.value is None
