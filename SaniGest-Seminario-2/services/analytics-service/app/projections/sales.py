"""Sales projection: see ``app.projections.common``."""

from psycopg import AsyncConnection

from app.contracts.sale_recorded import SaleRecordedEvent
from app.projections.common import claim_event
from app.projections.credits import subtract_credits


async def apply_sale(connection: AsyncConnection, event: SaleRecordedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    data = event.data
    async with connection.transaction():
        if not await claim_event(connection, event.event_id, event.event_type):
            return False
        cursor = await connection.execute(
            """
            INSERT INTO sales (sale_id, company_id, number, issue_date, due_date, payment_condition, receipt_type,
                               customer_id, created_by, subtotal, discount, itbis, total, occurred_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (sale_id) DO NOTHING
            """,
            (
                data.sale_id,
                data.company_id,
                data.number,
                data.issue_date,
                data.due_date,
                data.payment_condition.value,
                data.receipt_type,
                data.customer_id,
                data.created_by,
                data.subtotal,
                data.discount,
                data.itbis,
                data.total,
                event.occurred_at,
            ),
        )
        if cursor.rowcount == 1:
            async with connection.cursor() as lines:
                await lines.executemany(
                    """
                    INSERT INTO sale_lines (sale_id, line_no, company_id, issue_date, product_id, product_name,
                                            item_type, quantity, unit_price, subtotal, discount, itbis, total,
                                            parent_id, parent_name)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    [
                        (
                            data.sale_id,
                            index,
                            data.company_id,
                            data.issue_date,
                            line.product_id,
                            line.product_name,
                            line.item_type,
                            line.quantity,
                            line.unit_price,
                            line.subtotal,
                            line.discount,
                            line.itbis,
                            line.total,
                            line.parent_id,
                            line.parent_name,
                        )
                        for index, line in enumerate(data.lines, start=1)
                    ],
                )
            await subtract_credits(connection, data.sale_id)
    return True
