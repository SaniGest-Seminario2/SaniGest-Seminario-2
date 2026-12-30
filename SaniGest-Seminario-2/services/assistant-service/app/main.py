"""Assistant Service: application startup (equivalent to ``*Application.java``).

- HTTP (FastAPI, ``PORT``): health only. It is not published to the host.
- gRPC (``ASSISTANT_GRPC_PORT``): ``AssistantService`` for the gateway, with both JWTs.

It has no database: it stores no conversations. Startup: ``python -m app``.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import health
from app.assistant.agent import Agent
from app.clients.backends import Backends
from app.clients.company_permissions import CompanyPermissionClient
from app.clients.question_quota import QuestionQuota
from app.clients.service_token import ServiceTokenProvider
from app.config.settings import Settings, get_settings
from app.grpc.server import create_server
from app.grpc.servicer import AssistantServicer
from app.security.interceptor import AuthenticationInterceptor
from app.security.tokens import TokenValidator

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s - %(message)s")
log = logging.getLogger("assistant")

# Grace period to finish the calls in progress when shutting down.
_GRPC_SHUTDOWN_GRACE_SECONDS = 5


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        tokens = ServiceTokenProvider(settings)
        backends = Backends(settings, tokens)
        agent = Agent(settings, backends)
        if not agent.available:
            log.warning("Sin ANTHROPIC_API_KEY ni ASSISTANT_BASE_URL: el asistente responderá que no está disponible")
        server, port = create_server(AssistantServicer(settings, CompanyPermissionClient(backends),
                                                       QuestionQuota(backends), agent),
                                     AuthenticationInterceptor(TokenValidator(settings)), settings.grpc_port)
        await server.start()
        log.info("gRPC escuchando en el puerto %s (modelo %s)", port, settings.model)
        app.state.agent = agent
        try:
            yield
        finally:
            await server.stop(_GRPC_SHUTDOWN_GRACE_SECONDS)
            await backends.close()
            await tokens.close()

    app = FastAPI(title="SaniGest Assistant", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.include_router(health.router)
    return app
