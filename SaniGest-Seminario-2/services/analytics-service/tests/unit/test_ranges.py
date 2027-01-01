from datetime import date

import pytest

from app.queries.ranges import InvalidRange, resolve_range

TODAY = date(2026, 12, 24)


def resolve_test_range(start="", end=""):
    return resolve_range(start, end, timezone="America/Santo_Domingo", default_days=30, max_days=366, today=TODAY)


def test_defaults_to_last_30_days_including_today():
    assert (resolve_test_range().start, resolve_test_range().end) == (date(2026, 11, 25), TODAY)


def test_one_side_is_completed_with_the_default_span():
    assert resolve_test_range(start="2026-12-01").end == date(2026, 12, 30)
    assert resolve_test_range(end="2026-12-30").start == date(2026, 12, 1)


def test_explicit_range_and_single_day():
    assert (
        resolve_test_range("2026-12-01", "2026-12-31").start,
        resolve_test_range("2026-12-24", "2026-12-24").end,
    ) == (date(2026, 12, 1), TODAY)


@pytest.mark.parametrize("start, end", [
    ("2026-12-31", "2026-12-01"),   # reversed
    ("2025-01-01", "2026-12-31"),   # more than 366 days
    ("2026-13-01", ""),             # impossible date
    ("24/12/2026", ""),             # another format
    ("2026-12-1", ""),              # no zero
])
def test_invalid_ranges(start, end):
    with pytest.raises(InvalidRange):
        resolve_test_range(start, end)
