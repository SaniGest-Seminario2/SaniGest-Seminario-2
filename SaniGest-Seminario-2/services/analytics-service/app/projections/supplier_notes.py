"""Proyección de notas de proveedores: ver ``app.projections.common``."""

from decimal import Decimal

from psycopg import AsyncConnection

from app.contracts.supplier_note import SupplierNoteRecordedEvent
from app.projections.common import claim


async def apply_supplier_note(conn: AsyncConnection, event: SupplierNoteRecordedEvent) -> bool:
    """Devuelve ``False`` si el evento ya se había aplicado."""
    d = event.data
    sign = -1 if d.kind == "CREDIT" else 1
    async with conn.transaction():
        if not await claim(conn, event.event_id, event.event_type):
            return False
        await conn.execute(
            """
            INSERT INTO purchase_notes (note_id, purchase_id, company_id, number, note_date, purchase_type,
                                        expense_category, net, itbis, total, extra_cost)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (note_id) DO NOTHING
            """,
            (d.note_id, d.purchase_id, d.company_id, d.number, d.note_date, d.purchase_type, d.expense_category,
             sign * d.net, sign * d.itbis, sign * d.total, sign * (d.extra_cost or Decimal(0))),
        )
    return True
