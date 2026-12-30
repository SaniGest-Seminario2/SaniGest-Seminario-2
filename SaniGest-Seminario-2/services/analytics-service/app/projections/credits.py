"""Credit note projection: see ``app.projections.common``."""

from uuid import UUID

from psycopg import AsyncConnection

from app.contracts.sale_credited import SaleCreditedEvent
from app.projections.common import claim


async def apply_credit(conn: AsyncConnection, event: SaleCreditedEvent) -> bool:
    """Returns ``False`` if the event had already been applied."""
    d = event.data
    async with conn.transaction():
        if not await claim(conn, event.event_id, event.event_type):
            return False
        await conn.execute(
            """
            INSERT INTO sale_credits (credit_note_id, sale_id, company_id, number, credit_date, subtotal, discount,
                                      itbis, total)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
            """,
            (d.credit_note_id, d.sale_id, d.company_id, d.number, d.credit_date, d.subtotal, d.discount, d.itbis,
             d.total),
        )
        async with conn.cursor() as lines:
            await lines.executemany(
                """
                INSERT INTO sale_credit_lines (credit_note_id, sale_line, quantity, subtotal, discount, itbis, total)
                VALUES (%s, %s, %s, %s, %s, %s, %s)
                """,
                [(d.credit_note_id, ln.sale_line, ln.quantity, ln.subtotal, ln.discount, ln.itbis, ln.total)
                 for ln in d.lines],
            )
        await subtract_credits(conn, d.sale_id)
    return True


async def subtract_credits(conn: AsyncConnection, sale_id: UUID) -> None:
    """Subtracts the sale's pending notes from it. If it has not arrived yet, they are left for when it
    does.

    A fully credited sale is deleted: it must not count in the quantity or the average ticket.
    """
    cur = await conn.execute("SELECT 1 FROM sales WHERE sale_id = %s FOR UPDATE", (sale_id,))
    if await cur.fetchone() is None:
        return
    await conn.execute(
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
    await conn.execute(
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
    await conn.execute(
        """
        UPDATE sale_credit_lines cl SET product_id = l.product_id, item_type = l.item_type
        FROM sale_credits c JOIN sale_lines l ON l.sale_id = c.sale_id
        WHERE c.sale_id = %s AND NOT c.applied AND cl.credit_note_id = c.credit_note_id AND l.line_no = cl.sale_line
        """,
        (sale_id,),
    )
    await conn.execute(
        """
        UPDATE sale_credits c SET applied = TRUE, sale_date = s.issue_date
        FROM sales s WHERE s.sale_id = c.sale_id AND c.sale_id = %s AND NOT c.applied
        """,
        (sale_id,),
    )
    await conn.execute("DELETE FROM sale_lines WHERE sale_id = %s AND quantity <= 0", (sale_id,))
    await conn.execute(
        """
        DELETE FROM sales s WHERE sale_id = %(sale)s AND total = 0
          AND EXISTS (SELECT 1 FROM sale_credits c WHERE c.sale_id = %(sale)s)
        """,
        {"sale": sale_id},
    )
