"""Analytics Service.

Por ahora solo proyecta eventos y expone salud. La API de consulta para el dashboard llegará por gRPC a través del
gateway (como el resto de servicios); este servicio no se publica hacia el host.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI, Response, status

from app.config import Settings, get_settings
from app.consumer import EventConsumer
from app.db import create_pool, migrate

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")
log = logging.getLogger("analytics")


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        pool = create_pool(settings)
        # wait=True + timeout: sin base el arranque falla y el contenedor se reinicia (como los servicios Spring).
        await pool.open(wait=True, timeout=30)
        async with pool.connection() as conn:
            await migrate(conn)
        consumer = EventConsumer(settings, pool)
        if settings.kafka_enabled:
            consumer.start()
        app.state.pool = pool
        app.state.consumer = consumer
        try:
            yield
        finally:
            await consumer.stop()
            await pool.close()

    app = FastAPI(title="SaniGest Analytics", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)

    @app.get("/health/liveness")
    async def liveness():
        return {"status": "UP"}

    # Readiness = PostgreSQL. Kafka no cuenta: sin broker los eventos esperan y se consumen después.
    @app.get("/health/readiness")
    async def readiness(response: Response):
        try:
            async with app.state.pool.connection(timeout=2) as conn:
                await conn.execute("SELECT 1")
        except Exception:
            response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
            return {"status": "DOWN"}
        return {"status": "UP", "consumer": "UP" if app.state.consumer.running else "DOWN"}

    return app
