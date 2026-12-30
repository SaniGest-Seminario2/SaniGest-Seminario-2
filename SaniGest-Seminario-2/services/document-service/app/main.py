"""Document Service: application startup (equivalent to ``*Application.java``).

- HTTP (FastAPI, ``PORT``): health only. It is not published to the host.
- gRPC (``DOCUMENT_GRPC_PORT``): ``DocumentService`` for the other services, with their credential.

Startup: ``python -m app``.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import health
from app.config.settings import Settings, get_settings
from app.grpc.server import create_server
from app.grpc.servicer import DocumentServicer
from app.rendering.worker import Renderer
from app.security.interceptor import ServiceAuthenticationInterceptor
from app.security.tokens import ServiceTokenValidator

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")
log = logging.getLogger("document")

# Grace period to finish the calls in progress when shutting down.
_GRPC_SHUTDOWN_GRACE_SECONDS = 5


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        renderer = Renderer(settings.max_pages, settings.timeout_seconds, settings.max_parallel)
        server, port = create_server(DocumentServicer(settings.max_data_bytes, renderer),
                                     ServiceAuthenticationInterceptor(ServiceTokenValidator(settings)),
                                     settings.grpc_port)
        await server.start()
        log.info("gRPC listening on port %s", port)
        try:
            yield
        finally:
            await server.stop(_GRPC_SHUTDOWN_GRACE_SECONDS)

    app = FastAPI(title="SaniGest Documents", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.include_router(health.router)
    return app
