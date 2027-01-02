from datetime import date, timedelta
from decimal import Decimal

from app.queries.projection import HISTORY_DAYS, month_of, project_sales

TODAY = date(2026, 12, 24)  # Thursday; 7 days left: one of each day of the week


def every_day(start: date, end: date, amount: str = "100") -> dict[date, Decimal]:
    return {start + timedelta(days=offset): Decimal(amount) for offset in range((end - start).days + 1)}


def test_month_bounds():
    assert month_of(date(2028, 2, 10)).end == date(2028, 2, 29)
    assert (month_of(TODAY).start, month_of(TODAY).end) == (date(2026, 12, 1), date(2026, 12, 31))


def test_constant_sales_project_the_whole_month():
    projection = project_sales(TODAY, every_day(date(2026, 10, 29), TODAY), date(2026, 1, 1))
    assert (projection.actual, projection.projected, projection.previous_month) == (2400, 3100, 3000)
    assert projection.history_days == HISTORY_DAYS


def test_each_remaining_day_uses_its_weekday():
    # It only sells on Saturdays: one is left (12/26).
    totals = {day: total for day, total in every_day(date(2026, 10, 29), TODAY).items() if day.weekday() == 5}
    projection = project_sales(TODAY, totals, date(2026, 1, 1))
    assert (projection.actual, projection.projected) == (300, 400)


def test_today_counts_the_greater_of_sold_and_expected():
    totals = every_day(date(2026, 10, 29), TODAY)
    assert project_sales(TODAY, totals | {TODAY: Decimal(30)}, date(2026, 1, 1)).projected == 3100
    assert project_sales(TODAY, totals | {TODAY: Decimal(500)}, date(2026, 1, 1)).projected == 3500


def test_days_before_the_first_sale_are_not_zeros():
    first = TODAY - timedelta(days=14)
    projection = project_sales(TODAY, every_day(first, TODAY), first)
    assert (projection.history_days, projection.actual, projection.projected) == (14, 1500, 2200)


def test_without_enough_history_there_is_no_projection():
    first = TODAY - timedelta(days=13)
    projection = project_sales(TODAY, every_day(first, TODAY), first)
    assert (projection.history_days, projection.actual, projection.projected) == (13, 1400, None)
    empty = project_sales(TODAY, {}, None)
    assert (empty.history_days, empty.actual, empty.projected) == (0, 0, None)


def test_last_day_and_january():
    last = date(2026, 12, 31)
    assert project_sales(last, every_day(date(2026, 11, 1), last), date(2026, 1, 1)).projected == 3100
    projection = project_sales(date(2027, 1, 1), every_day(date(2026, 11, 6), date(2027, 1, 1)), date(2026, 1, 1))
    assert (projection.actual, projection.previous_month, projection.projected) == (100, 3100, 3100)
