"""Importes de una respuesta: solo se muestran los que salieron de una consulta.

Un modelo puede inventar un total o sumar mal unas filas. Aquí no se juzga el texto, solo si cada importe está en los
datos. No cubre porcentajes ni cantidades sin formato de importe.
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
# «quince mil pesos», «fifteen thousand pesos»: no se puede comparar con los datos, así que no se acepta.
_IN_WORDS = re.compile(r"(?<!\d)(?<!\d\s)\b(?:cien|ciento|cientos|mil|mill[oó]n|millones|hundred|thousand|millions?)\s+"
                       r"(?:(?:de|of|Dominican)\s+)?pesos\b", re.IGNORECASE)
_PLAIN = re.compile(r"-?\d+(?:\.\d+)?")


def _parse(number: str) -> Decimal:
    """«1,234.50», «1.234,50» y «1234.5»: el último separador es decimal si le siguen una o dos cifras."""
    head, decimals = number, ""
    if match := re.fullmatch(r"(.*)[.,](\d{1,2})", number):
        head, decimals = match.groups()
    return Decimal(re.sub(r"[.,]", "", head) + (f".{decimals}" if decimals else ""))


def _scale(word: str) -> int:
    return 1 if not word else 1000 if word in ("mil", "thousand", "k") else 1_000_000


def amounts(text: str) -> set[Decimal]:
    """Importes escritos en un texto, sin signo."""
    found = set()
    for m in _AMOUNT.finditer(text):
        scale = (m["sa"] or m["sb"] or "").lower()
        found.add(_parse(m["a"] or m["b"] or m["c"]) * _scale(scale))
    return found


def known(data: Any) -> Iterable[Decimal]:
    """Números que contiene el resultado de una herramienta, sin signo."""
    if isinstance(data, dict):
        data = list(data.values())
    if isinstance(data, list | tuple):
        for value in data:
            yield from known(value)
    elif isinstance(data, str) and not _PLAIN.fullmatch(data):
        yield from amounts(data)
    elif data is not None and not isinstance(data, bool) and _PLAIN.fullmatch(str(data)):
        yield abs(Decimal(str(data)))


def unsupported(text: str, valid: Collection[Decimal]) -> list[str]:
    """Importes del texto que no están en ``valid``. Escritos sin centavos, vale el redondeo."""
    def backed(value: Decimal) -> bool:
        whole = value == value.to_integral_value()
        return value in valid or (whole and value >= 100 and any(abs(value - v) < 1 for v in valid))

    return [f"{v:,.2f}" for v in sorted(amounts(text)) if not backed(v)] + _IN_WORDS.findall(text)
