from datetime import date, timedelta
from decimal import Decimal

from app.queries.alerts import check_sales

TODAY = date(2026, 12, 24)
RECENT = date(2026, 12, 10)  # first day of the 14 recent ones
OLD = date(2026, 1, 1)


def sales(recent: str, baseline: str = "100") -> dict[date, Decimal]:
    """Same amount every day: ``baseline`` in the previous 56 days and ``recent`` in the last 14."""
    days = [TODAY - timedelta(days=offset) for offset in range(1, 71)]
    return {day: Decimal(recent if day >= RECENT else baseline) for day in days}


def test_drop_reports_the_period_and_the_expected_amount():
    drop = check_sales(TODAY, sales("50"), OLD).drop
    assert (drop.period.start, drop.period.end) == (RECENT, date(2026, 12, 23))
    assert (drop.total, drop.expected) == (700, 1400)


def test_threshold_is_thirty_percent():
    assert check_sales(TODAY, sales("70"), OLD).drop is not None
    assert check_sales(TODAY, sales("70.01"), OLD).drop is None
    assert check_sales(TODAY, sales("150"), OLD).drop is None


def test_today_does_not_count():
    assert check_sales(TODAY, sales("50") | {TODAY: Decimal(5000)}, OLD).drop.total == 700


def test_stopping_completely_is_a_drop_but_never_selling_is_not():
    assert check_sales(TODAY, sales("0"), OLD).drop.total == 0
    assert check_sales(TODAY, {}, OLD).drop is None


def test_short_history_uses_whole_weeks_and_needs_four():
    enough = RECENT - timedelta(days=30)  # 30 days: uses 28
    totals = {day: total for day, total in sales("50").items() if day >= enough}
    assert check_sales(TODAY, totals, enough).drop.expected == 1400
    assert not check_sales(TODAY, sales("0"), RECENT - timedelta(days=27)).evaluated
    assert not check_sales(TODAY, {}, None).evaluated
