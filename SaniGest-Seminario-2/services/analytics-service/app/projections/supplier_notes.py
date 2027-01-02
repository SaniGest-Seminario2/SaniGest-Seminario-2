"""Supplier note projection: see ``app.projections.common``."""

from decimal import Decimal

from psycopg import AsyncConnection

from app.contracts.supplier_note import SupplierNoteRecordedEvent
from app.projections.common import claim_event


async def apply_supplier_note(connection: AsyncConnection, event: SupplierNoteRecordedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    data = event.data
    sign = -1 if data.kind == "CREDIT" else 1
    async with connection.transaction():
        if not await claim_event(connection, event.event_id, event.event_type):
            return False
        await connection.execute(
            """
            INSERT INTO purchase_notes (note_id, purchase_id, company_id, number, note_date, purchase_type,
                                        expense_category, net, itbis, total, extra_cost)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (note_id) DO NOTHING
            """,
            (
                data.note_id,
                data.purchase_id,
                data.company_id,
                data.number,
                data.note_date,
                data.purchase_type,
                data.expense_category,
                sign * data.net,
                sign * data.itbis,
                sign * data.total,
                sign * (data.extra_cost or Decimal(0)),
            ),
        )
    return True
