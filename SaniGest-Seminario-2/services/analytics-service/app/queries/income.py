"""Income statement of the range: net sales, cost of what was sold and expenses (docs/report-api.md).

Without ITBIS, except the one the company takes to cost: that one, the selective tax, other fees and the legal tip are
``extra_cost``.
"""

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
    expenses: list[tuple[str, Decimal]]  # (ExpenseCategory, total), from highest to lowest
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


async def income_statement(connection: AsyncConnection, company_id: int, date_range: DateRange) -> IncomeStatement:
    params = {"company": company_id, "start": date_range.start, "end": date_range.end}
    # Sales are stored net of their credit notes. Here each note is added back on its invoice's date and subtracted
    # on its own: that way a refund today does not change a month already filed.
    cursor = await connection.execute(
        """
        SELECT coalesce(sum(subtotal), 0), coalesce(sum(discount), 0)
        FROM (
            SELECT subtotal, discount FROM sales
            WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(end)s
            UNION ALL
            SELECT subtotal, discount FROM sale_credits
            WHERE company_id = %(company)s AND sale_date BETWEEN %(start)s AND %(end)s
            UNION ALL
            SELECT -subtotal, -discount FROM sale_credits
            WHERE company_id = %(company)s AND sale_date IS NOT NULL AND credit_date BETWEEN %(start)s AND %(end)s
        ) parts
        """,
        params,
    )
    sales, discounts = await cursor.fetchone()

    # Unit cost: weighted average of the initial stock and what was bought up to the day of the sale. That way a day's
    # cost depends neither on the requested range nor on later purchases. If it was sold without initial stock and
    # before the first purchase, that first purchase's; if it was never bought, the one in its record.
    # What was returned goes out at the same cost it was sold at. Supplier notes do not change the unit cost: they
    # carry an amount, not the products it belongs to.
    cursor = await connection.execute(
        """
        WITH credited AS (
            SELECT cl.product_id, c.sale_date, c.credit_date, cl.quantity, cl.subtotal - cl.discount AS net
            FROM sale_credits c JOIN sale_credit_lines cl USING (credit_note_id)
            WHERE c.company_id = %(company)s AND c.sale_date IS NOT NULL AND cl.item_type = 'PRODUCT'
        ), parts AS (
            SELECT product_id, issue_date, quantity, subtotal - discount AS net FROM sale_lines
            WHERE company_id = %(company)s AND issue_date BETWEEN %(start)s AND %(end)s AND item_type = 'PRODUCT'
            UNION ALL
            SELECT product_id, sale_date, quantity, net FROM credited WHERE sale_date BETWEEN %(start)s AND %(end)s
            UNION ALL
            SELECT product_id, sale_date, -quantity, -net FROM credited WHERE credit_date BETWEEN %(start)s AND %(end)s
        ), sold AS (
            SELECT product_id, issue_date, sum(quantity) AS quantity, sum(net) AS net
            FROM parts GROUP BY product_id, issue_date HAVING sum(quantity) <> 0
        ), costed AS (
            SELECT sold.*, coalesce(prior.unit_cost, later.unit_cost, card.unit_cost) AS unit_cost
            FROM sold
            LEFT JOIN product_costs card
                   ON card.product_id = sold.product_id AND card.company_id = %(company)s AND card.unit_cost > 0
            LEFT JOIN LATERAL (
                SELECT sum(cost) / nullif(sum(quantity), 0) AS unit_cost
                FROM (
                    SELECT card.opening_stock * card.unit_cost AS cost, card.opening_stock AS quantity
                    UNION ALL
                    SELECT p.subtotal - p.discount + p.extra_cost, p.quantity FROM purchase_lines p
                    WHERE p.company_id = %(company)s AND p.product_id = sold.product_id
                      AND p.document_date <= sold.issue_date AND p.quantity > 0
                ) stock
            ) prior ON TRUE
            LEFT JOIN LATERAL (
                SELECT sum(p.subtotal - p.discount + p.extra_cost) / sum(p.quantity) AS unit_cost
                FROM purchase_lines p
                WHERE p.company_id = %(company)s AND p.product_id = sold.product_id AND p.quantity > 0
                GROUP BY p.document_date ORDER BY p.document_date LIMIT 1
            ) later ON prior.unit_cost IS NULL
        )
        SELECT coalesce(sum(quantity * unit_cost), 0),
               coalesce(sum(net) FILTER (WHERE unit_cost IS NULL AND quantity > 0), 0),
               count(DISTINCT product_id) FILTER (WHERE unit_cost IS NULL AND quantity > 0)
        FROM costed
        """,
        params,
    )
    cost, uncosted_sales, uncosted_products = await cursor.fetchone()

    # A supplier's note changes the expense on its own date, like a credit note to a customer.
    cursor = await connection.execute(
        """
        SELECT category, sum(net) AS total
        FROM (
            SELECT coalesce(expense_category, 'OTHER') AS category, subtotal - discount + extra_cost AS net
            FROM purchases
            WHERE company_id = %(company)s AND document_date BETWEEN %(start)s AND %(end)s AND type = 'EXPENSE'
            UNION ALL
            SELECT coalesce(expense_category, 'OTHER'), net + extra_cost FROM purchase_notes
            WHERE company_id = %(company)s AND note_date BETWEEN %(start)s AND %(end)s AND purchase_type = 'EXPENSE'
        ) parts
        GROUP BY category HAVING sum(net) <> 0 ORDER BY total DESC, category
        """,
        params,
    )
    # The cost is rounded here: the profits match the figures shown.
    return IncomeStatement(sales, discounts, Decimal(cost).quantize(_CENT, rounding=ROUND_HALF_UP),
                           list(await cursor.fetchall()), uncosted_sales, uncosted_products)
