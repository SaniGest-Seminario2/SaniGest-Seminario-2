"""Purchase projection: see ``app.projections.common``."""

from decimal import Decimal

from psycopg import AsyncConnection

from app.contracts.purchase_recorded import PurchaseRecordedEvent
from app.projections.common import claim_event


async def apply_purchase(connection: AsyncConnection, event: PurchaseRecordedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    data = event.data
    extra = data.extra_cost or Decimal(0)
    net = data.subtotal - data.discount
    async with connection.transaction():
        if not await claim_event(connection, event.event_id, event.event_type):
            return False
        cursor = await connection.execute(
            """
            INSERT INTO purchases (purchase_id, company_id, number, type, document_date, due_date, payment_condition,
                                   reception_status, supplier_id, expense_category, asset_category, created_by,
                                   subtotal, discount, itbis, total, extra_cost, occurred_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (purchase_id) DO NOTHING
            """,
            (
                data.purchase_id,
                data.company_id,
                data.number,
                data.type,
                data.document_date,
                data.due_date,
                data.payment_condition.value,
                data.reception_status,
                data.supplier_id,
                data.expense_category,
                data.asset_category,
                data.created_by,
                data.subtotal,
                data.discount,
                data.itbis,
                data.total,
                extra,
                event.occurred_at,
            ),
        )
        if cursor.rowcount == 1 and data.lines:
            async with connection.cursor() as lines:
                await lines.executemany(
                    """
                    INSERT INTO purchase_lines (purchase_id, line_no, company_id, document_date, product_id,
                                                product_name, description, quantity, unit_cost, subtotal, discount,
                                                itbis, total, extra_cost)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    [
                        (
                            data.purchase_id,
                            index,
                            data.company_id,
                            data.document_date,
                            line.product_id,
                            line.product_name,
                            line.description,
                            line.quantity,
                            line.unit_cost,
                            line.subtotal,
                            line.discount,
                            line.itbis,
                            line.total,
                            # The invoice carries them as a total: they are split according to each line's amount.
                            extra * (line.subtotal - line.discount) / net if net else Decimal(0),
                        )
                        for index, line in enumerate(data.lines, start=1)
                    ],
                )
    return True
