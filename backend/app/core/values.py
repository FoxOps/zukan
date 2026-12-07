"""Lenient parsing of values read from card sources."""

from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from typing import Any


def parse_date(value: str | None) -> date | None:
    """Day of an ISO date or date-time (`2024-05-31`, `2024-05-31T10:00:00Z`, ...); None when
    missing or unreadable."""
    if not value:
        return None
    try:
        return datetime.fromisoformat(value).date()
    except ValueError:
        pass
    try:
        return date.fromisoformat(value[:10])
    except ValueError:
        return None


def to_price(value: Any) -> Decimal | None:
    """A positive price from a number, a numeric string or `{"amount": ...}`; None otherwise."""
    if isinstance(value, dict):
        value = value.get("amount")
    if value is None or isinstance(value, bool):
        return None
    try:
        price = Decimal(str(value))
    except InvalidOperation:
        return None
    return price if price.is_finite() and price > 0 else None
