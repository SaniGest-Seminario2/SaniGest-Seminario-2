"""Consultas del dashboard sobre las tablas de hechos (``app/db/migrations``). Siempre filtradas por empresa."""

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


async def sales_totals(conn: AsyncConnection, company_id: int, r: DateRange) -> SalesTotals:
    cur = await conn.execute(
        """
        SELECT count(*), coalesce(sum(subtotal), 0), coalesce(sum(discount), 0), coalesce(sum(itbis), 0),
               coalesce(sum(total), 0),
               coalesce(sum(total) FILTER (WHERE payment_condition = 'CASH'), 0),
               coalesce(sum(total) FILTER (WHERE payment_condition = 'CREDIT'), 0)
        FROM sales WHERE company_id = %s AND issue_date BETWEEN %s AND %s
        """,
        (company_id, r.start, r.end),
    )
    return SalesTotals(*await cur.fetchone())


async def purchase_totals(conn: AsyncConnection, company_id: int, r: DateRange) -> PurchaseTotals:
    cur = await conn.execute(
        """
        SELECT count(*), coalesce(sum(total), 0),
               coalesce(sum(total) FILTER (WHERE type = 'PURCHASE'), 0),
               coalesce(sum(total) FILTER (WHERE type = 'EXPENSE'), 0),
               coalesce(sum(total) FILTER (WHERE type = 'ASSET'), 0)
        FROM net_purchases WHERE company_id = %s AND document_date BETWEEN %s AND %s
        """,
        (company_id, r.start, r.end),
    )
    return PurchaseTotals(*await cur.fetchone())


async def daily_sales(conn: AsyncConnection, company_id: int, r: DateRange) -> list[DailySales]:
    cur = await conn.execute(
        """
        SELECT day, sale_count, total, coalesce(cash_total, 0), coalesce(credit_total, 0)
        FROM daily_sales WHERE company_id = %s AND day BETWEEN %s AND %s ORDER BY day
        """,
        (company_id, r.start, r.end),
    )
    return [DailySales(*row) for row in await cur.fetchall()]


async def daily_purchases(conn: AsyncConnection, company_id: int, r: DateRange) -> list[DailyPurchases]:
    cur = await conn.execute(
        """
        SELECT day, type, document_count, total
        FROM daily_purchases WHERE company_id = %s AND day BETWEEN %s AND %s ORDER BY day, type
        """,
        (company_id, r.start, r.end),
    )
    return [DailyPurchases(*row) for row in await cur.fetchall()]


async def top_products(conn: AsyncConnection, company_id: int, r: DateRange, limit: int,
                       item_type: str | None) -> list[TopProduct]:
    # Nombre: el de la venta más reciente del rango (un producto puede cambiar de nombre).
    cur = await conn.execute(
        """
        SELECT product_id::text,
               (array_agg(product_name ORDER BY issue_date DESC, sale_id))[1],
               (array_agg(item_type ORDER BY issue_date DESC, sale_id))[1],
               sum(quantity), sum(total)
        FROM sale_lines
        WHERE company_id = %s AND issue_date BETWEEN %s AND %s AND (%s::text IS NULL OR item_type = %s::text)
        GROUP BY product_id
        ORDER BY sum(total) DESC, product_id
        LIMIT %s
        """,
        (company_id, r.start, r.end, item_type, item_type, limit),
    )
    return [TopProduct(*row) for row in await cur.fetchall()]
