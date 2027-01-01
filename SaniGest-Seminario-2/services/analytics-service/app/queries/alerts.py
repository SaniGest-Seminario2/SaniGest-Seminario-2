"""Dashboard alerts: sales drop and customers who stopped buying.

- Drop: the sales of the last ``RECENT_DAYS`` full days (excluding today) are 30% or more below the pace of the previous
  ``BASELINE_DAYS``. They are whole weeks: both periods have the same days of the week.
- Customer who stopped buying: they had a habit (``MIN_PURCHASE_DAYS`` days with purchases in the last year) and have
  gone without buying for more than ``SILENCE_FACTOR`` times their usual interval, and never less than
  ``MIN_SILENCE_DAYS`` days.
"""

from collections.abc import Mapping
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import Decimal

from psycopg import AsyncConnection

from app.queries.dashboard import ZERO, daily_sales
from app.queries.ranges import DateRange

RECENT_DAYS = 14
BASELINE_DAYS = 56
MIN_BASELINE_DAYS = 28
DROP_THRESHOLD = Decimal("0.30")

CUSTOMER_WINDOW_DAYS = 365
MIN_PURCHASE_DAYS = 3
SILENCE_FACTOR = 3
MIN_SILENCE_DAYS = 14
MAX_CUSTOMERS = 10


@dataclass(frozen=True)
class SalesDrop:
    period: DateRange
    total: Decimal
    expected: Decimal  # what would have been sold at the previous pace


@dataclass(frozen=True)
class SalesCheck:
    evaluated: bool  # False: not enough history to compare
    drop: SalesDrop | None = None


@dataclass(frozen=True)
class InactiveCustomer:
    customer_id: str
    last_purchase: date
    days_since: int
    usual_interval: int
    total: Decimal


@dataclass(frozen=True)
class InactiveCustomers:
    count: int  # all of them, even though the list is limited to MAX_CUSTOMERS
    customers: list[InactiveCustomer]


def check_sales(today: date, totals: Mapping[date, Decimal], first_sale: date | None) -> SalesCheck:
    recent = DateRange(today - timedelta(days=RECENT_DAYS), today - timedelta(days=1))
    available = min(BASELINE_DAYS, (recent.start - first_sale).days) if first_sale else 0
    baseline_days = available // 7 * 7
    if baseline_days < MIN_BASELINE_DAYS:
        return SalesCheck(evaluated=False)
    baseline_start = recent.start - timedelta(days=baseline_days)
    total = sum((day_total for day, day_total in totals.items() if recent.start <= day <= recent.end), ZERO)
    baseline = sum((day_total for day, day_total in totals.items() if baseline_start <= day < recent.start), ZERO)
    expected = baseline * RECENT_DAYS / baseline_days
    if expected > 0 and total <= expected * (1 - DROP_THRESHOLD):
        return SalesCheck(True, SalesDrop(recent, total, expected))
    return SalesCheck(True)


async def sales_check(connection: AsyncConnection, company_id: int, today: date) -> SalesCheck:
    cursor = await connection.execute("SELECT min(issue_date) FROM sales WHERE company_id = %s", (company_id,))
    (first_sale,) = await cursor.fetchone()
    start = today - timedelta(days=RECENT_DAYS + BASELINE_DAYS)
    days = await daily_sales(connection, company_id, DateRange(start, today))
    return check_sales(today, {day.day: day.total for day in days}, first_sale)


async def inactive_customers(connection: AsyncConnection, company_id: int, today: date) -> InactiveCustomers:
    """Those who bought the most first. Several invoices on the same day count as a single purchase day."""
    cursor = await connection.execute(
        """
        WITH habits AS (
            SELECT customer_id, max(issue_date) AS last_purchase, sum(total) AS total,
                   (max(issue_date) - min(issue_date))::numeric / (count(DISTINCT issue_date) - 1) AS usual_interval
            FROM sales
            WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(today)s
            GROUP BY customer_id
            HAVING count(DISTINCT issue_date) >= %(min_days)s
        )
        SELECT count(*) OVER (), customer_id::text, last_purchase, %(today)s::date - last_purchase,
               round(usual_interval)::int, total
        FROM habits
        WHERE %(today)s::date - last_purchase > greatest(%(min_silence)s, usual_interval * %(factor)s)
        ORDER BY total DESC, customer_id
        LIMIT %(limit)s
        """,
        {"company": company_id, "start": today - timedelta(days=CUSTOMER_WINDOW_DAYS), "today": today,
         "min_days": MIN_PURCHASE_DAYS, "min_silence": MIN_SILENCE_DAYS, "factor": SILENCE_FACTOR,
         "limit": MAX_CUSTOMERS},
    )
    rows = await cursor.fetchall()
    return InactiveCustomers(rows[0][0] if rows else 0, [InactiveCustomer(*row[1:]) for row in rows])
