"""Amounts in an answer: only the ones that came from a query are shown.

A model can make up a total or add up some rows wrong. The text is not judged here, only whether each amount is in
the data. It does not cover percentages or quantities that are not formatted as amounts.
"""

import re
from collections.abc import Collection, Iterable
from decimal import Decimal
from typing import Any

_NUMBER = r"\d(?:[\d.,]*\d)?"
_SCALE = r"(?:\s*(?P<{}>mil|mill[oó]n(?:es)?|thousand|millions?|[km])\b)?"
_AMOUNT = re.compile(
    rf"(?:\$|\bDOP)\s*-?\s*(?P<a>{_NUMBER}){_SCALE.format('sa')}"
    rf"|(?<![\w.,/-])(?P<b>{_NUMBER}){_SCALE.format('sb')}\s*(?:(?:de|of|Dominican)\s+)?(?:pesos|DOP)\b"
    r"|(?<![\w.,/-])(?P<c>\d{1,3}(?:,\d{3})+(?:\.\d{2})?|\d+\.\d{2})(?![\d%]|[.,]\d|\s*%)", re.IGNORECASE)
# «quince mil pesos», «fifteen thousand pesos»: it cannot be compared with the data, so it is not accepted.
_IN_WORDS = re.compile(r"(?<!\d)(?<!\d\s)\b(?:cien|ciento|cientos|mil|mill[oó]n|millones|hundred|thousand|millions?)\s+"
                       r"(?:(?:de|of|Dominican)\s+)?pesos\b", re.IGNORECASE)
_PLAIN = re.compile(r"-?\d+(?:\.\d+)?")


def _parse(number: str) -> Decimal:
    """«1,234.50», «1.234,50» and «1234.5»: the last separator is decimal if one or two digits follow it."""
    head, decimals = number, ""
    if match := re.fullmatch(r"(.*)[.,](\d{1,2})", number):
        head, decimals = match.groups()
    return Decimal(re.sub(r"[.,]", "", head) + (f".{decimals}" if decimals else ""))


def _scale(word: str) -> int:
    return 1 if not word else 1000 if word in ("mil", "thousand", "k") else 1_000_000


def extract_amounts(text: str) -> set[Decimal]:
    """Amounts written in a text, unsigned."""
    found = set()
    for match in _AMOUNT.finditer(text):
        scale = (match["sa"] or match["sb"] or "").lower()
        found.add(_parse(match["a"] or match["b"] or match["c"]) * _scale(scale))
    return found


def known_amounts(data: Any) -> Iterable[Decimal]:
    """Numbers contained in a tool's result, unsigned."""
    if isinstance(data, dict):
        data = list(data.values())
    if isinstance(data, list | tuple):
        for value in data:
            yield from known_amounts(value)
    elif isinstance(data, str) and not _PLAIN.fullmatch(data):
        yield from extract_amounts(data)
    elif data is not None and not isinstance(data, bool) and _PLAIN.fullmatch(str(data)):
        yield abs(Decimal(str(data)))


def unsupported_amounts(text: str, valid: Collection[Decimal]) -> list[str]:
    """Amounts in the text that are not in ``valid``. Written without cents, rounding is accepted."""
    def is_supported(value: Decimal) -> bool:
        whole = value == value.to_integral_value()
        return value in valid or (whole and value >= 100 and any(abs(value - valid_value) < 1 for valid_value in valid))

    return [
        f"{amount:,.2f}" for amount in sorted(extract_amounts(text)) if not is_supported(amount)
    ] + _IN_WORDS.findall(text)
