"""PostgreSQL real con Testcontainers (misma imagen que compose). Sin Docker, los tests de base se saltan."""

import asyncio
import sys

import pytest

if sys.platform == "win32":
    # psycopg async no funciona con el ProactorEventLoop por defecto de Windows.
    asyncio.set_event_loop_policy(asyncio.WindowsSelectorEventLoopPolicy())


@pytest.fixture(scope="session")
def postgres_url():
    try:
        from testcontainers.postgres import PostgresContainer

        container = PostgresContainer("postgres:17", driver=None)
        container.start()
    except Exception as e:  # Docker no disponible
        pytest.skip(f"PostgreSQL de prueba no disponible: {e}")
    try:
        yield container.get_connection_url()
    finally:
        container.stop()


@pytest.fixture(scope="session")
async def pool(postgres_url):
    from psycopg_pool import AsyncConnectionPool

    from app.db.pool import migrate

    async with AsyncConnectionPool(postgres_url, min_size=1, max_size=4) as pool:
        async with pool.connection() as conn:
            await migrate(conn)
        yield pool


@pytest.fixture
async def db(pool):
    async with pool.connection() as conn:
        await conn.execute(
            "TRUNCATE processed_events, sale_credit_lines, sale_credits, sale_lines, sales, purchase_lines, purchases, "
            "purchase_notes, product_costs"
        )
    return pool
