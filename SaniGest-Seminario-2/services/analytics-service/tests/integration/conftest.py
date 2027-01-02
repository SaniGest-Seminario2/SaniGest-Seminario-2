"""Real PostgreSQL with Testcontainers (same image as compose). Without Docker, the database tests are skipped."""

import asyncio
import sys

import pytest

if sys.platform == "win32":
    # psycopg async does not work with Windows' default ProactorEventLoop.
    asyncio.set_event_loop_policy(asyncio.WindowsSelectorEventLoopPolicy())


@pytest.fixture(scope="session")
def postgres_url():
    try:
        from testcontainers.postgres import PostgresContainer

        container = PostgresContainer("postgres:17", driver=None)
        container.start()
    except Exception as error:  # Docker not available
        pytest.skip(f"PostgreSQL de prueba no disponible: {error}")
    try:
        yield container.get_connection_url()
    finally:
        container.stop()


@pytest.fixture(scope="session")
async def pool(postgres_url):
    from psycopg_pool import AsyncConnectionPool

    from app.db.pool import migrate

    async with AsyncConnectionPool(postgres_url, min_size=1, max_size=12) as pool:
        async with pool.connection() as connection:
            await migrate(connection)
        yield pool


@pytest.fixture
async def db(pool):
    async with pool.connection() as connection:
        await connection.execute(
            "TRUNCATE processed_events, sale_credit_lines, sale_credits, sale_lines, sales, purchase_lines, purchases, "
            "purchase_notes, product_costs"
        )
    return pool
