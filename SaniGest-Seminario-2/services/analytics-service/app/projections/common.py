"""Applies the events to the fact tables.

Each event is applied in a transaction together with its row in ``processed_events``: if the event was already
there, nothing is touched (idempotent against at-least-once delivery). A document already present with another
``eventId`` is not duplicated either (``ON CONFLICT DO NOTHING`` on the document's key): recorded sales and
purchases are immutable.
"""

from uuid import UUID

from psycopg import AsyncConnection


async def claim_event(connection: AsyncConnection, event_id: UUID, event_type: str) -> bool:
    """Marks the event as processed. ``False`` if it already was."""
    cursor = await connection.execute(
        "INSERT INTO processed_events (event_id, event_type) VALUES (%s, %s) ON CONFLICT DO NOTHING",
        (event_id, event_type),
    )
    return cursor.rowcount == 1
