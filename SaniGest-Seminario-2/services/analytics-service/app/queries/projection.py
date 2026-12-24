"""Proyección de ventas del mes en curso.

    proyectado = vendido en el mes + promedio reciente de cada día de la semana × los días que faltan

El promedio sale de los últimos ``HISTORY_DAYS`` días anteriores a hoy (sin contar hoy, que está incompleto) e incluye
los días sin ventas. Para hoy se toma lo mayor entre lo ya vendido y el promedio.
"""

from collections.abc import Mapping
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import Decimal

from psycopg import AsyncConnection

from app.queries.dashboard import ZERO, daily_sales
from app.queries.ranges import DateRange

HISTORY_DAYS = 56  # 8 semanas: cada día de la semana aparece 8 veces
MIN_HISTORY_DAYS = 14  # con menos no hay al menos dos muestras de cada día de la semana

_DAY = timedelta(days=1)


@dataclass(frozen=True)
class SalesProjection:
    month: DateRange
    as_of: date
    actual: Decimal
    projected: Decimal | None  # None: historial insuficiente
    previous_month: Decimal
    history_days: int


def month_of(day: date) -> DateRange:
    first = day.replace(day=1)
    return DateRange(first, (first + timedelta(days=31)).replace(day=1) - _DAY)


def _days(start: date, end: date) -> list[date]:
    return [start + timedelta(days=i) for i in range((end - start).days + 1)]


def project(today: date, totals: Mapping[date, Decimal], first_sale: date | None) -> SalesProjection:
    """``totals``: ventas por día desde el mes anterior o el inicio del historial, lo que empiece antes, hasta hoy."""
    month = month_of(today)
    previous = month_of(month.start - _DAY)

    def total(start: date, end: date) -> Decimal:
        return sum((totals.get(day, ZERO) for day in _days(start, end)), ZERO)

    # Los días anteriores a la primera venta de la empresa no son días sin ventas: no hay datos de ellos.
    history = _days(max(today - timedelta(days=HISTORY_DAYS), first_sale), today - _DAY) if first_sale else []
    actual = total(month.start, today)
    projected = None
    if len(history) >= MIN_HISTORY_DAYS:
        average = {}
        for weekday in range(7):
            samples = [totals.get(day, ZERO) for day in history if day.weekday() == weekday]
            average[weekday] = sum(samples, ZERO) / len(samples)
        projected = actual + max(ZERO, average[today.weekday()] - totals.get(today, ZERO))
        projected += sum((average[day.weekday()] for day in _days(today + _DAY, month.end)), ZERO)
    return SalesProjection(month, today, actual, projected, total(previous.start, previous.end), len(history))


async def sales_projection(conn: AsyncConnection, company_id: int, today: date) -> SalesProjection:
    cur = await conn.execute("SELECT min(issue_date) FROM sales WHERE company_id = %s", (company_id,))
    (first_sale,) = await cur.fetchone()
    start = min(month_of(month_of(today).start - _DAY).start, today - timedelta(days=HISTORY_DAYS))
    days = await daily_sales(conn, company_id, DateRange(start, today))
    return project(today, {d.day: d.total for d in days}, first_sale)
