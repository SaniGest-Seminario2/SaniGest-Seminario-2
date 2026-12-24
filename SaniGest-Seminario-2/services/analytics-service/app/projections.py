"""Aplica los eventos a las tablas de hechos.

Cada evento se aplica en una transacción junto con su fila en ``processed_events``: si el evento ya estaba, no se
toca nada (idempotente ante la entrega at-least-once). Un documento ya presente con otro ``eventId`` tampoco se
duplica (``ON CONFLICT DO NOTHING`` sobre la clave del documento): ventas y compras registradas son inmutables.
"""

from psycopg import AsyncConnection

from app.events import PurchaseRecordedEvent, SaleRecordedEvent


async def _claim(conn: AsyncConnection, event_id, event_type: str) -> bool:
    cur = await conn.execute(
        "INSERT INTO processed_events (event_id, event_type) VALUES (%s, %s) ON CONFLICT DO NOTHING",
        (event_id, event_type),
    )
    return cur.rowcount == 1


async def apply_sale(conn: AsyncConnection, event: SaleRecordedEvent) -> bool:
    """Devuelve ``False`` si el evento ya se había aplicado."""
    d = event.data
    async with conn.transaction():
        if not await _claim(conn, event.event_id, event.event_type):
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
    return True


async def apply_purchase(conn: AsyncConnection, event: PurchaseRecordedEvent) -> bool:
    """Devuelve ``False`` si el evento ya se había aplicado."""
    d = event.data
    async with conn.transaction():
        if not await _claim(conn, event.event_id, event.event_type):
            return False
        cur = await conn.execute(
            """
            INSERT INTO purchases (purchase_id, company_id, number, type, document_date, due_date, payment_condition,
                                   reception_status, supplier_id, expense_category, asset_category, created_by,
                                   subtotal, discount, itbis, total, occurred_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (purchase_id) DO NOTHING
            """,
            (d.purchase_id, d.company_id, d.number, d.type, d.document_date, d.due_date, d.payment_condition.value,
             d.reception_status, d.supplier_id, d.expense_category, d.asset_category, d.created_by, d.subtotal,
             d.discount, d.itbis, d.total, event.occurred_at),
        )
        if cur.rowcount == 1 and d.lines:
            async with conn.cursor() as lines:
                await lines.executemany(
                    """
                    INSERT INTO purchase_lines (purchase_id, line_no, company_id, document_date, product_id,
                                                product_name, description, quantity, unit_cost, subtotal, discount,
                                                itbis, total)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    [(d.purchase_id, i, d.company_id, d.document_date, ln.product_id, ln.product_name,
                      ln.description, ln.quantity, ln.unit_cost, ln.subtotal, ln.discount, ln.itbis, ln.total)
                     for i, ln in enumerate(d.lines, start=1)],
                )
    return True
