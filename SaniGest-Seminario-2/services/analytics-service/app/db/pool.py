"""Pool de conexiones y migraciones.

Las migraciones son archivos ``app/db/migrations/NNN_nombre.sql`` que se aplican en orden al arrancar, cada uno en su
transacción, y quedan anotados en ``schema_migrations``. Un archivo aplicado no se modifica: los cambios van en uno
nuevo. Un bloqueo consultivo evita que dos réplicas migren a la vez.
"""

import logging
from importlib import resources

from psycopg import AsyncConnection
from psycopg.conninfo import make_conninfo
from psycopg_pool import AsyncConnectionPool

from app.config.settings import Settings

log = logging.getLogger(__name__)

_MIGRATION_LOCK = 7_310_001  # identificador arbitrario y fijo del bloqueo consultivo


def conninfo(settings: Settings) -> str:
    if settings.db_password:
        return make_conninfo(settings.db_url, password=settings.db_password)
    return settings.db_url


def create_pool(settings: Settings) -> AsyncConnectionPool:
    # open=False: se abre en el lifespan; si la base no está, el servicio arranca igual y readiness queda en DOWN.
    return AsyncConnectionPool(conninfo(settings), min_size=1, max_size=settings.db_pool_max, open=False)


def _migrations() -> list[tuple[str, str]]:
    files = resources.files("app.db.migrations")
    sql = sorted(f for f in files.iterdir() if f.name.endswith(".sql"))
    return [(f.name.removesuffix(".sql"), f.read_text(encoding="utf-8")) for f in sql]


async def migrate(conn: AsyncConnection) -> list[str]:
    """Aplica las migraciones pendientes. Devuelve las que aplicó."""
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
