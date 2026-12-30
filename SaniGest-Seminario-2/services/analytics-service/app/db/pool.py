"""Connection pool and migrations.

The migrations are ``app/db/migrations/NNN_name.sql`` files applied in order at startup, each in its own transaction,
and noted in ``schema_migrations``. An applied file is not modified: changes go in a new one. An advisory lock
prevents two replicas from migrating at the same time.
"""

import logging
from importlib import resources

from psycopg import AsyncConnection
from psycopg.conninfo import make_conninfo
from psycopg_pool import AsyncConnectionPool

from app.config.settings import Settings

log = logging.getLogger(__name__)

_MIGRATION_LOCK = 7_310_001  # arbitrary and fixed identifier of the advisory lock


def conninfo(settings: Settings) -> str:
    if settings.db_password:
        return make_conninfo(settings.db_url, password=settings.db_password)
    return settings.db_url


def create_pool(settings: Settings) -> AsyncConnectionPool:
    # open=False: it is opened in the lifespan; without the database the service starts anyway and readiness stays DOWN.
    return AsyncConnectionPool(conninfo(settings), min_size=1, max_size=settings.db_pool_max, open=False)


def _migrations() -> list[tuple[str, str]]:
    files = resources.files("app.db.migrations")
    sql = sorted(f for f in files.iterdir() if f.name.endswith(".sql"))
    return [(f.name.removesuffix(".sql"), f.read_text(encoding="utf-8")) for f in sql]


async def migrate(conn: AsyncConnection) -> list[str]:
    """Applies the pending migrations. Returns the ones it applied."""
    applied: list[str] = []
    async with conn.transaction():
        await conn.execute("SELECT pg_advisory_xact_lock(%s)", (_MIGRATION_LOCK,))
        await conn.execute(
            "CREATE TABLE IF NOT EXISTS schema_migrations ("
            " version TEXT PRIMARY KEY, applied_at TIMESTAMPTZ NOT NULL DEFAULT now())"
        )
        cur = await conn.execute("SELECT version FROM schema_migrations")
        done = {row[0] for row in await cur.fetchall()}
        for version, sql in _migrations():
            if version in done:
                continue
            await conn.execute(sql)
            await conn.execute("INSERT INTO schema_migrations (version) VALUES (%s)", (version,))
            applied.append(version)
    for version in applied:
        log.info("Migración aplicada: %s", version)
    return applied
