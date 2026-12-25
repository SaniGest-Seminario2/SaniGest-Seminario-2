"""Rango de fechas de las consultas: ``from``/``to`` inclusivos en AAAA-MM-DD (fecha de negocio)."""

from dataclasses import dataclass
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo


class InvalidRange(ValueError):
    """Mensaje apto para el cliente (INVALID_ARGUMENT)."""


@dataclass(frozen=True)
class DateRange:
    start: date
    end: date


def _parse(field: str, value: str) -> date | None:
    """``None`` si está vacío; error si no es exactamente AAAA-MM-DD válido."""
    value = value.strip()
    if not value:
        return None
    try:
        if len(value) == 10:
            return date.fromisoformat(value)
    except ValueError:
        pass
    raise InvalidRange(f"{field}: Debe ser una fecha AAAA-MM-DD")


def business_today(timezone: str) -> date:
    return datetime.now(ZoneInfo(timezone)).date()


def resolve(start: str, end: str, *, timezone: str, default_days: int, max_days: int,
            today: date | None = None) -> DateRange:
    """Vacíos = últimos ``default_days`` días hasta hoy; con uno solo, el otro se completa con ``default_days``."""
    first, last = _parse("from", start), _parse("to", end)
    span = timedelta(days=default_days - 1)
    if first is None and last is None:
        last = today or business_today(timezone)
        first = last - span
    elif first is None:
        first = last - span
    elif last is None:
        last = first + span
    if first > last:
        raise InvalidRange("from: No puede ser posterior a to")
    if (last - first).days + 1 > max_days:
        raise InvalidRange(f"El rango no puede superar {max_days} días")
    return DateRange(first, last)
