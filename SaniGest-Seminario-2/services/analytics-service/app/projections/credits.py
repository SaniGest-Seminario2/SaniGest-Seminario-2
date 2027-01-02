"""Credit note projection: see ``app.projections.common``."""

from uuid import UUID

from psycopg import AsyncConnection

from app.contracts.sale_credited import SaleCreditedEvent
from app.projections.common import claim_event


async def apply_credit(connection: AsyncConnection, event: SaleCreditedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    data = event.data
    async with connection.transaction():
        if not await claim_event(connection, event.event_id, event.event_type):
            return False
        await connection.execute(
            """
            INSERT INTO sale_credits (credit_note_id, sale_id, company_id, number, credit_date, subtotal, discount,
                                      itbis, total)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
            """,
            (
                data.credit_note_id,
                data.sale_id,
                data.company_id,
                data.number,
                data.credit_date,
                data.subtotal,
                data.discount,
                data.itbis,
                data.total,
            ),
        )
        async with connection.cursor() as lines:
            await lines.executemany(
                """
                INSERT INTO sale_credit_lines (credit_note_id, sale_line, quantity, subtotal, discount, itbis, total)
                VALUES (%s, %s, %s, %s, %s, %s, %s)
                """,
                [
                    (
                        data.credit_note_id,
                        line.sale_line,
                        line.quantity,
                        line.subtotal,
                        line.discount,
                        line.itbis,
                        line.total,
                    )
                    for line in data.lines
                ],
            )
        await subtract_credits(connection, data.sale_id)
    return True


async def subtract_credits(connection: AsyncConnection, sale_id: UUID) -> None:
    """Subtracts the sale's pending notes from it. If it has not arrived yet, they are left for when it
    does.

    A fully credited sale is deleted: it must not count in the quantity or the average ticket.
    """
    cursor = await connection.execute("SELECT 1 FROM sales WHERE sale_id = %s FOR UPDATE", (sale_id,))
    if await cursor.fetchone() is None:
        return
    await connection.execute(
        """
        UPDATE sale_lines l
        SET quantity = l.quantity - c.quantity, subtotal = l.subtotal - c.subtotal,
            discount = l.discount - c.discount, itbis = l.itbis - c.itbis, total = l.total - c.total
        FROM (SELECT cl.sale_line, sum(cl.quantity) AS quantity, sum(cl.subtotal) AS subtotal,
                     sum(cl.discount) AS discount, sum(cl.itbis) AS itbis, sum(cl.total) AS total
              FROM sale_credits n JOIN sale_credit_lines cl USING (credit_note_id)
              WHERE n.sale_id = %(sale)s AND NOT n.applied GROUP BY cl.sale_line) c
        WHERE l.sale_id = %(sale)s AND l.line_no = c.sale_line
        """,
        {"sale": sale_id},
    )
    await connection.execute(
        """
        UPDATE sales s
        SET subtotal = s.subtotal - c.subtotal, discount = s.discount - c.discount, itbis = s.itbis - c.itbis,
            total = s.total - c.total
        FROM (SELECT sum(subtotal) AS subtotal, sum(discount) AS discount, sum(itbis) AS itbis, sum(total) AS total
              FROM sale_credits WHERE sale_id = %(sale)s AND NOT applied HAVING count(*) > 0) c
        WHERE s.sale_id = %(sale)s
        """,
        {"sale": sale_id},
    )
    # Before deleting what was fully returned: the invoice's month in the income statement comes from here.
    await connection.execute(
        """
        UPDATE sale_credit_lines cl SET product_id = l.product_id, item_type = l.item_type
        FROM sale_credits c JOIN sale_lines l ON l.sale_id = c.sale_id
        WHERE c.sale_id = %s AND NOT c.applied AND cl.credit_note_id = c.credit_note_id AND l.line_no = cl.sale_line
        """,
        (sale_id,),
    )
    await connection.execute(
        """
        UPDATE sale_credits c SET applied = TRUE, sale_date = s.issue_date
        FROM sales s WHERE s.sale_id = c.sale_id AND c.sale_id = %s AND NOT c.applied
        """,
        (sale_id,),
    )
    await connection.execute("DELETE FROM sale_lines WHERE sale_id = %s AND quantity <= 0", (sale_id,))
    await connection.execute(
        """
        DELETE FROM sales s WHERE sale_id = %(sale)s AND total = 0
          AND EXISTS (SELECT 1 FROM sale_credits c WHERE c.sale_id = %(sale)s)
        """,
        {"sale": sale_id},
    )
