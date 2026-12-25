"""Estado de resultados del rango, sin ITBIS: ventas netas, costo de lo vendido y gastos (docs/report-api.md)."""

from dataclasses import dataclass
from decimal import ROUND_HALF_UP, Decimal

from psycopg import AsyncConnection

from app.queries.ranges import DateRange

_CENT = Decimal("0.01")


@dataclass(frozen=True)
class IncomeStatement:
    sales: Decimal
    discounts: Decimal
    cost: Decimal
    expenses: list[tuple[str, Decimal]]  # (ExpenseCategory, total), de mayor a menor
    uncosted_sales: Decimal
    uncosted_products: int

    @property
    def net_sales(self) -> Decimal:
        return self.sales - self.discounts

    @property
    def gross_profit(self) -> Decimal:
        return self.net_sales - self.cost

    @property
    def total_expenses(self) -> Decimal:
        return sum((total for _, total in self.expenses), Decimal(0))

    @property
    def operating_profit(self) -> Decimal:
        return self.gross_profit - self.total_expenses


async def income_statement(conn: AsyncConnection, company_id: int, r: DateRange) -> IncomeStatement:
    params = {"company": company_id, "start": r.start, "end": r.end}
    cur = await conn.execute(
        """
        SELECT coalesce(sum(subtotal), 0), coalesce(sum(discount), 0)
        FROM sales WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(end)s
        """,
        params,
    )
    sales, discounts = await cur.fetchone()

    # Costo unitario: promedio ponderado de lo comprado hasta el día de la venta. Así el costo de un día no depende del
    # rango pedido ni de las compras posteriores. Si se vendió antes de la primera compra, el de esa primera compra.
    cur = await conn.execute(
        """
        WITH sold AS (
            SELECT product_id, issue_date, sum(quantity) AS quantity, sum(subtotal - discount) AS net
            FROM sale_lines
            WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(end)s
              AND item_type = 'PRODUCT' AND quantity > 0
            GROUP BY product_id, issue_date
        ), costed AS (
            SELECT sold.*, coalesce(prior.unit_cost, later.unit_cost) AS unit_cost
            FROM sold
            LEFT JOIN LATERAL (
                SELECT sum(p.subtotal - p.discount) / sum(p.quantity) AS unit_cost
                FROM purchase_lines p
                WHERE p.company_id = %(company)s AND p.product_id = sold.product_id
                  AND p.document_date <= sold.issue_date AND p.quantity > 0
            ) prior ON TRUE
            LEFT JOIN LATERAL (
                SELECT sum(p.subtotal - p.discount) / sum(p.quantity) AS unit_cost
                FROM purchase_lines p
                WHERE p.company_id = %(company)s AND p.product_id = sold.product_id AND p.quantity > 0
                GROUP BY p.document_date ORDER BY p.document_date LIMIT 1
            ) later ON prior.unit_cost IS NULL
        )
        SELECT coalesce(sum(quantity * unit_cost), 0),
               coalesce(sum(net) FILTER (WHERE unit_cost IS NULL), 0),
               count(DISTINCT product_id) FILTER (WHERE unit_cost IS NULL)
        FROM costed
        """,
        params,
    )
    cost, uncosted_sales, uncosted_products = await cur.fetchone()

    cur = await conn.execute(
        """
        SELECT coalesce(expense_category, 'OTHER') AS category, sum(subtotal - discount) AS total
        FROM purchases
        WHERE company_id = %(company)s AND document_date BETWEEN %(start)s AND %(end)s AND type = 'EXPENSE'
        GROUP BY 1 ORDER BY total DESC, category
        """,
        params,
    )
    # El costo se redondea aquí: las utilidades cuadran con las cifras que se muestran.
    return IncomeStatement(sales, discounts, Decimal(cost).quantize(_CENT, rounding=ROUND_HALF_UP),
                           list(await cur.fetchall()), uncosted_sales, uncosted_products)
