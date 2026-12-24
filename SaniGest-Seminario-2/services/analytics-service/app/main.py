"""Analytics Service: arranque de la aplicación (equivalente a ``*Application.java``).

Por ahora solo proyecta eventos y expone salud. La API de consulta para el dashboard llegará por gRPC a través del
gateway (como el resto de servicios); este servicio no se publica hacia el host.

Arranque: ``uvicorn app.main:create_app --factory``.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import health
from app.config.settings import Settings, get_settings
from app.db.pool import create_pool, migrate
from app.messaging.consumer import EventConsumer

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")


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
    app.include_router(health.router)
    return app
