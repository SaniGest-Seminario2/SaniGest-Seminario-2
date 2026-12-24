"""Autorización distribuida con Company Service (``CheckPermissions``), como ``CompanyPermissionClient`` de Java.

Company Service evalúa la membresía ACTIVE del usuario del JWT reenviado. Sin caché: una suspensión o un cambio de
rol aplica en la siguiente llamada. **Fail-closed**: cualquier error o respuesta ambigua es denegación.
"""

import grpc

from app.clients.service_token import ServiceTokenError, ServiceTokenProvider
from app.config.settings import Settings
from app.grpc.generated import company_pb2, company_pb2_grpc


class PermissionDenied(Exception):
    """El usuario no tiene el permiso (o la empresa no existe para él)."""


class PermissionCheckUnavailable(Exception):
    """No se pudo decidir: Company Service o Keycloak no respondieron."""


class Unauthenticated(Exception):
    """Company Service rechazó el JWT del usuario."""


class CompanyPermissionClient:
    def __init__(self, settings: Settings, tokens: ServiceTokenProvider, channel: grpc.aio.Channel | None = None):
        self._channel = channel or grpc.aio.insecure_channel(settings.company_grpc_target)
        self._stub = company_pb2_grpc.CompanyServiceStub(self._channel)
        self._tokens = tokens
        self._timeout = settings.company_grpc_timeout

    async def require(self, company_id: int, permission: str, authorization: str,
                      correlation_id: str | None = None) -> None:
        try:
            service_token = await self._tokens.token()
        except ServiceTokenError:
            raise PermissionCheckUnavailable from None
        metadata = [("authorization", authorization), ("x-service-authorization", f"Bearer {service_token}")]
        if correlation_id:
            metadata.append(("x-correlation-id", correlation_id))
        try:
            response = await self._stub.CheckPermissions(
                company_pb2.CheckPermissionsRequest(company_id=company_id, permissions=[permission]),
                metadata=metadata, timeout=self._timeout,
            )
        except grpc.aio.AioRpcError as e:
            if e.code() == grpc.StatusCode.UNAUTHENTICATED:
                raise Unauthenticated from None
            if e.code() in (grpc.StatusCode.PERMISSION_DENIED, grpc.StatusCode.NOT_FOUND,
                            grpc.StatusCode.INVALID_ARGUMENT):
                raise PermissionDenied from None
            raise PermissionCheckUnavailable from None
        # Solo cuenta una decisión explícita para este permiso.
        if not any(d.permission == permission and d.allowed for d in response.decisions):
            raise PermissionDenied

    async def close(self) -> None:
        await self._channel.close()
