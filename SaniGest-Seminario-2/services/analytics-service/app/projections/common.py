"""Aplica los eventos a las tablas de hechos.

Cada evento se aplica en una transacción junto con su fila en ``processed_events``: si el evento ya estaba, no se
toca nada (idempotente ante la entrega at-least-once). Un documento ya presente con otro ``eventId`` tampoco se
duplica (``ON CONFLICT DO NOTHING`` sobre la clave del documento): ventas y compras registradas son inmutables.
"""

from uuid import UUID

from psycopg import AsyncConnection


async def claim(conn: AsyncConnection, event_id: UUID, event_type: str) -> bool:
    """Marca el evento como procesado. ``False`` si ya lo estaba."""
    cur = await conn.execute(
        "INSERT INTO processed_events (event_id, event_type) VALUES (%s, %s) ON CONFLICT DO NOTHING",
        (event_id, event_type),
    )
    return cur.rowcount == 1
