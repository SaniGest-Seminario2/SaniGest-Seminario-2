"""Proyección de ventas: ver ``app.projections.common``."""

from psycopg import AsyncConnection

from app.contracts.sale_recorded import SaleRecordedEvent
from app.projections.common import claim
from app.projections.credits import subtract_credits


async def apply_sale(conn: AsyncConnection, event: SaleRecordedEvent) -> bool:
    """Devuelve ``False`` si el evento ya se había aplicado."""
    d = event.data
    async with conn.transaction():
        if not await claim(conn, event.event_id, event.event_type):
            return False
        cur = await conn.execute(
            """
            INSERT INTO sales (sale_id, company_id, number, issue_date, due_date, payment_condition, receipt_type,
                               customer_id, created_by, subtotal, discount, itbis, total, occurred_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (sale_id) DO NOTHING
            """,
            (d.sale_id, d.company_id, d.number, d.issue_date, d.due_date, d.payment_condition.value, d.receipt_type,
             d.customer_id, d.created_by, d.subtotal, d.discount, d.itbis, d.total, event.occurred_at),
        )
        if cur.rowcount == 1:
            async with conn.cursor() as lines:
                await lines.executemany(
                    """
                    INSERT INTO sale_lines (sale_id, line_no, company_id, issue_date, product_id, product_name,
                                            item_type, quantity, unit_price, subtotal, discount, itbis, total)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    [(d.sale_id, i, d.company_id, d.issue_date, ln.product_id, ln.product_name, ln.item_type,
                      ln.quantity, ln.unit_price, ln.subtotal, ln.discount, ln.itbis, ln.total)
                     for i, ln in enumerate(d.lines, start=1)],
                )
            await subtract_credits(conn, d.sale_id)
    return True
