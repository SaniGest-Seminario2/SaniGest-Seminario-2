"""Analytics Service: application startup (equivalent to ``*Application.java``).

- HTTP (FastAPI, ``PORT``): health only. It is not published to the host.
- gRPC (``ANALYTICS_GRPC_PORT``): ``AnalyticsService`` for the gateway, with both JWTs and
  ``REPORTS_READ``.
- Kafka: projection of sales and purchases in the background.

Startup: ``python -m app``.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import health
from app.clients.company_permissions import CompanyPermissionClient
from app.clients.service_token import ServiceTokenProvider
from app.config.settings import Settings, get_settings
from app.db.pool import create_pool, migrate
from app.grpc.server import create_server
from app.grpc.servicer import AnalyticsServicer
from app.messaging.consumer import EventConsumer
from app.security.interceptor import AuthenticationInterceptor
from app.security.tokens import TokenValidator

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")
log = logging.getLogger("analytics")

# Grace period to finish the calls in progress when shutting down.
_GRPC_SHUTDOWN_GRACE_SECONDS = 5


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        pool = create_pool(settings)
        await pool.open(wait=True, timeout=settings.db_startup_timeout)
        async with pool.connection() as connection:
            await migrate(connection)

        tokens = ServiceTokenProvider(settings)
        permissions = CompanyPermissionClient(settings, tokens)
        server, port = create_server(AnalyticsServicer(settings, pool, permissions),
                                     AuthenticationInterceptor(TokenValidator(settings)), settings.grpc_port)
        await server.start()
        log.info("gRPC listening on port %s", port)

        consumer = EventConsumer(settings, pool)
        if settings.kafka_enabled:
            consumer.start()
        app.state.pool = pool
        app.state.consumer = consumer
        app.state.settings = settings
        try:
            yield
        finally:
            await server.stop(_GRPC_SHUTDOWN_GRACE_SECONDS)
            await consumer.stop()
            await permissions.close()
            await tokens.close()
            await pool.close()

    app = FastAPI(title="SaniGest Analytics", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.include_router(health.router)
    return app
