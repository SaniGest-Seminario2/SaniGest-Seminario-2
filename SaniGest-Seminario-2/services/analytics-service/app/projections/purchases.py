"""Purchase projection: see ``app.projections.common``."""

from decimal import Decimal

from psycopg import AsyncConnection

from app.contracts.purchase_recorded import PurchaseRecordedEvent
from app.projections.common import claim


async def apply_purchase(conn: AsyncConnection, event: PurchaseRecordedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    d = event.data
    extra = d.extra_cost or Decimal(0)
    net = d.subtotal - d.discount
    async with conn.transaction():
        if not await claim(conn, event.event_id, event.event_type):
            return False
        cur = await conn.execute(
            """
            INSERT INTO purchases (purchase_id, company_id, number, type, document_date, due_date, payment_condition,
                                   reception_status, supplier_id, expense_category, asset_category, created_by,
                                   subtotal, discount, itbis, total, extra_cost, occurred_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (purchase_id) DO NOTHING
            """,
            (d.purchase_id, d.company_id, d.number, d.type, d.document_date, d.due_date, d.payment_condition.value,
             d.reception_status, d.supplier_id, d.expense_category, d.asset_category, d.created_by, d.subtotal,
             d.discount, d.itbis, d.total, extra, event.occurred_at),
        )
        if cur.rowcount == 1 and d.lines:
            async with conn.cursor() as lines:
                await lines.executemany(
                    """
                    INSERT INTO purchase_lines (purchase_id, line_no, company_id, document_date, product_id,
                                                product_name, description, quantity, unit_cost, subtotal, discount,
                                                itbis, total, extra_cost)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    [(d.purchase_id, i, d.company_id, d.document_date, ln.product_id, ln.product_name,
                      ln.description, ln.quantity, ln.unit_cost, ln.subtotal, ln.discount, ln.itbis, ln.total,
                      # The invoice carries them as a total: they are split according to each line's amount.
                      extra * (ln.subtotal - ln.discount) / net if net else Decimal(0))
                     for i, ln in enumerate(d.lines, start=1)],
                )
    return True
