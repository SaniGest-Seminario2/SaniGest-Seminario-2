"""Projection of the products' initial cost: see ``app.projections.common``."""

from psycopg import AsyncConnection

from app.contracts.product_cost import ProductCostEvent
from app.projections.common import claim


async def apply_product_cost(conn: AsyncConnection, event: ProductCostEvent) -> bool:
    """Returns ``False`` if the event had already been applied.

    Correcting the record's cost only counts until the product's first sale, or if it had no cost before: afterwards
    it would change the profit of months already closed.
    """
    d = event.data
    async with conn.transaction():
        if not await claim(conn, event.event_id, event.event_type):
            return False
        await conn.execute(
            """
            INSERT INTO product_costs (product_id, company_id, opening_stock, unit_cost)
            VALUES (%s, %s, %s, %s)
            ON CONFLICT (product_id) DO UPDATE SET unit_cost = EXCLUDED.unit_cost
            WHERE product_costs.unit_cost = 0 OR NOT EXISTS (
                SELECT 1 FROM sale_lines s
                WHERE s.company_id = product_costs.company_id AND s.product_id = product_costs.product_id)
            """,
            (d.product_id, d.company_id, d.opening_stock, d.unit_cost),
        )
    return True
