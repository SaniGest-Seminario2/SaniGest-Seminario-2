"""Sales projection for the current month.

    projected = sold in the month + recent average of each day of the week × the days left

The average comes from the last ``HISTORY_DAYS`` days before today (not counting today, which is incomplete) and
includes the days without sales. For today it takes the greater of what was already sold and the average.
"""

from collections.abc import Mapping
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import Decimal

from psycopg import AsyncConnection

from app.queries.dashboard import ZERO, daily_sales
from app.queries.ranges import DateRange

HISTORY_DAYS = 56  # 8 weeks: each day of the week appears 8 times
MIN_HISTORY_DAYS = 14  # with fewer there are not at least two samples of each day of the week

_DAY = timedelta(days=1)


@dataclass(frozen=True)
class SalesProjection:
    month: DateRange
    as_of: date
    actual: Decimal
    projected: Decimal | None  # None: not enough history
    previous_month: Decimal
    history_days: int


def month_of(day: date) -> DateRange:
    first = day.replace(day=1)
    return DateRange(first, (first + timedelta(days=31)).replace(day=1) - _DAY)


def _days(start: date, end: date) -> list[date]:
    return [start + timedelta(days=offset) for offset in range((end - start).days + 1)]


def project_sales(today: date, totals: Mapping[date, Decimal], first_sale: date | None) -> SalesProjection:
    """``totals``: sales per day up to today, from the previous month or the start of the history (the earliest)."""
    month = month_of(today)
    previous = month_of(month.start - _DAY)

    def total_between(start: date, end: date) -> Decimal:
        return sum((totals.get(day, ZERO) for day in _days(start, end)), ZERO)

    # The days before the company's first sale are not days without sales: there is no data for them.
    history = _days(max(today - timedelta(days=HISTORY_DAYS), first_sale), today - _DAY) if first_sale else []
    actual = total_between(month.start, today)
    projected = None
    if len(history) >= MIN_HISTORY_DAYS:
        average = {}
        for weekday in range(7):
            samples = [totals.get(day, ZERO) for day in history if day.weekday() == weekday]
            average[weekday] = sum(samples, ZERO) / len(samples)
        projected = actual + max(ZERO, average[today.weekday()] - totals.get(today, ZERO))
        projected += sum((average[day.weekday()] for day in _days(today + _DAY, month.end)), ZERO)
    return SalesProjection(month, today, actual, projected, total_between(previous.start, previous.end), len(history))


async def sales_projection(connection: AsyncConnection, company_id: int, today: date) -> SalesProjection:
    cursor = await connection.execute("SELECT min(issue_date) FROM sales WHERE company_id = %s", (company_id,))
    (first_sale,) = await cursor.fetchone()
    start = min(month_of(month_of(today).start - _DAY).start, today - timedelta(days=HISTORY_DAYS))
    days = await daily_sales(connection, company_id, DateRange(start, today))
    return project_sales(today, {day.day: day.total for day in days}, first_sale)
