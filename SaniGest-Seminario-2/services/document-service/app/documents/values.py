"""Typed values: the PDF shows them as text and the Excel file writes them as numbers and dates.

Same formats as the application (the frontend's ``shared/lib``), in both languages: ``DD/MM/YYYY`` and ``1,234.50``.
"""

from dataclasses import dataclass
from datetime import date
from decimal import Decimal
from enum import StrEnum

NOTHING = "—"


class Kind(StrEnum):
    TEXT = "TEXT"
    MONEY = "MONEY"
    QUANTITY = "QUANTITY"
    PERCENT = "PERCENT"
    INTEGER = "INTEGER"
    DATE = "DATE"

    @property
    def numeric(self) -> bool:
        return self not in (Kind.TEXT, Kind.DATE)


@dataclass(frozen=True)
class Value:
    kind: Kind
    raw: str | Decimal | date | None

    def __str__(self) -> str:
        if self.raw is None or self.raw == "":
            return NOTHING
        match self.kind:
            case Kind.TEXT:
                return self.raw
            case Kind.DATE:
                return f"{self.raw:%d/%m/%Y}"
            case Kind.MONEY:
                return f"{self.raw:,.2f}"
            case Kind.INTEGER:
                return f"{self.raw:,.0f}"
            case Kind.PERCENT:
                return f"{_trimmed(self.raw)}%"
            case Kind.QUANTITY:
                return _trimmed(self.raw)


def _trimmed(number: Decimal) -> str:
    """Without trailing zeros: ``1,250.5``."""
    text = f"{number:,f}"
    return text.rstrip("0").rstrip(".") if "." in text else text


def text_value(raw: str | None) -> Value:
    return Value(Kind.TEXT, raw)


def money_value(raw: Decimal | None) -> Value:
    return Value(Kind.MONEY, raw)


def quantity_value(raw: Decimal | None) -> Value:
    return Value(Kind.QUANTITY, raw)


def percent_value(raw: Decimal | None) -> Value:
    return Value(Kind.PERCENT, raw)


def day_value(raw: date | None) -> Value:
    return Value(Kind.DATE, raw)


def tax_id(raw: str) -> str:
    """RNC (9 digits) as ``131-23456-7`` and national ID (11) as ``223-4455555-3``; any other value stays the same."""
    digits = "".join(character for character in raw if character.isdigit())
    match len(digits):
        case 9:
            return f"RNC {digits[:3]}-{digits[3:8]}-{digits[8]}"
        case 11:
            return f"Cédula {digits[:3]}-{digits[3:10]}-{digits[10]}"
        case _:
            return raw
