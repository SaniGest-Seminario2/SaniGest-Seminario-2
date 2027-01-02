"""Dashboard queries on the fact tables (``app/db/migrations``). Always filtered by company."""

from dataclasses import dataclass
from datetime import date
from decimal import Decimal

from psycopg import AsyncConnection

from app.queries.ranges import DateRange

ZERO = Decimal("0")


@dataclass(frozen=True)
class SalesTotals:
    count: int
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    cash: Decimal
    credit: Decimal


@dataclass(frozen=True)
class PurchaseTotals:
    count: int
    total: Decimal
    purchases: Decimal
    expenses: Decimal
    assets: Decimal


@dataclass(frozen=True)
class DailySales:
    day: date
    count: int
    total: Decimal
    cash: Decimal
    credit: Decimal


@dataclass(frozen=True)
class DailyPurchases:
    day: date
    type: str
    count: int
    total: Decimal


@dataclass(frozen=True)
class TopProduct:
    product_id: str
    product_name: str
    item_type: str
    quantity: Decimal
    total: Decimal


async def sales_totals(connection: AsyncConnection, company_id: int, date_range: DateRange) -> SalesTotals:
    cursor = await connection.execute(
        """
        SELECT count(*), coalesce(sum(subtotal), 0), coalesce(sum(discount), 0), coalesce(sum(itbis), 0),
               coalesce(sum(total), 0),
               coalesce(sum(total) FILTER (WHERE payment_condition = 'CASH'), 0),
               coalesce(sum(total) FILTER (WHERE payment_condition = 'CREDIT'), 0)
        FROM sales WHERE company_id = %s AND issue_date BETWEEN %s AND %s
        """,
        (company_id, date_range.start, date_range.end),
    )
    return SalesTotals(*await cursor.fetchone())


async def purchase_totals(connection: AsyncConnection, company_id: int, date_range: DateRange) -> PurchaseTotals:
    cursor = await connection.execute(
        """
        SELECT count(*), coalesce(sum(total), 0),
               coalesce(sum(total) FILTER (WHERE type = 'PURCHASE'), 0),
               coalesce(sum(total) FILTER (WHERE type = 'EXPENSE'), 0),
               coalesce(sum(total) FILTER (WHERE type = 'ASSET'), 0)
        FROM net_purchases WHERE company_id = %s AND document_date BETWEEN %s AND %s
        """,
        (company_id, date_range.start, date_range.end),
    )
    return PurchaseTotals(*await cursor.fetchone())


async def daily_sales(connection: AsyncConnection, company_id: int, date_range: DateRange) -> list[DailySales]:
    cursor = await connection.execute(
        """
        SELECT day, sale_count, total, coalesce(cash_total, 0), coalesce(credit_total, 0)
        FROM daily_sales WHERE company_id = %s AND day BETWEEN %s AND %s ORDER BY day
        """,
        (company_id, date_range.start, date_range.end),
    )
    return [DailySales(*row) for row in await cursor.fetchall()]


async def daily_purchases(connection: AsyncConnection, company_id: int, date_range: DateRange) -> list[DailyPurchases]:
    cursor = await connection.execute(
        """
        SELECT day, type, document_count, total
        FROM daily_purchases WHERE company_id = %s AND day BETWEEN %s AND %s ORDER BY day, type
        """,
        (company_id, date_range.start, date_range.end),
    )
    return [DailyPurchases(*row) for row in await cursor.fetchall()]


async def top_products(connection: AsyncConnection, company_id: int, date_range: DateRange, limit: int,
                       item_type: str | None, group_variants: bool) -> list[TopProduct]:
    # Name: that of the most recent sale in the range (a product's name may change).
    cursor = await connection.execute(
        """
        WITH sold AS (
            SELECT CASE WHEN %(grouped)s THEN coalesce(parent_id, product_id) ELSE product_id END AS item_id,
                   CASE WHEN %(grouped)s THEN coalesce(parent_name, product_name) ELSE product_name END AS item_name,
                   item_type, quantity, total, issue_date, sale_id
            FROM sale_lines
            WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(end)s
              AND (%(type)s::text IS NULL OR item_type = %(type)s::text)
        )
        SELECT item_id::text,
               (array_agg(item_name ORDER BY issue_date DESC, sale_id))[1],
               (array_agg(item_type ORDER BY issue_date DESC, sale_id))[1],
               sum(quantity), sum(total)
        FROM sold
        GROUP BY item_id
        ORDER BY sum(total) DESC, item_id
        LIMIT %(limit)s
        """,
        {"company": company_id, "start": date_range.start, "end": date_range.end, "type": item_type,
         "grouped": group_variants, "limit": limit},
    )
    return [TopProduct(*row) for row in await cursor.fetchall()]


async def has_variants_sold(connection: AsyncConnection, company_id: int, date_range: DateRange) -> bool:
    cursor = await connection.execute(
        """
        SELECT EXISTS (SELECT 1 FROM sale_lines
                       WHERE company_id = %s AND issue_date BETWEEN %s AND %s AND parent_id IS NOT NULL)
        """,
        (company_id, date_range.start, date_range.end),
    )
    return (await cursor.fetchone())[0]
