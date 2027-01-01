"""Distributed authorization with Company Service (``CheckPermissions``), like Java's ``CompanyPermissionClient``.

Company Service evaluates the ACTIVE membership of the forwarded JWT's user. No cache: a suspension or a role
change applies on the next call. **Fail-closed**: any error or ambiguous response is a denial.
"""

import grpc

from app.clients.service_token import ServiceTokenError, ServiceTokenProvider
from app.config.settings import Settings
from app.grpc.generated import company_pb2, company_pb2_grpc


class PermissionDenied(Exception):
    """The user does not have the permission (or the company does not exist for them)."""


class PermissionCheckUnavailable(Exception):
    """It could not be decided: Company Service or Keycloak did not answer."""


class Unauthenticated(Exception):
    """Company Service rejected the user's JWT."""


class CompanyPermissionClient:
    def __init__(self, settings: Settings, tokens: ServiceTokenProvider, channel: grpc.aio.Channel | None = None):
        self._channel = channel or grpc.aio.insecure_channel(settings.company_grpc_target)
        self._stub = company_pb2_grpc.CompanyServiceStub(self._channel)
        self._tokens = tokens
        self._timeout = settings.company_grpc_timeout

    async def require_permission(self, company_id: int, permission: str, authorization: str,
                      correlation_id: str | None = None) -> None:
        try:
            service_token = await self._tokens.get_token()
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
        except grpc.aio.AioRpcError as error:
            if error.code() == grpc.StatusCode.UNAUTHENTICATED:
                raise Unauthenticated from None
            if error.code() in (grpc.StatusCode.PERMISSION_DENIED, grpc.StatusCode.NOT_FOUND,
                            grpc.StatusCode.INVALID_ARGUMENT):
                raise PermissionDenied from None
            raise PermissionCheckUnavailable from None
        # Only an explicit decision for this permission counts.
        if not any(decision.permission == permission and decision.allowed for decision in response.decisions):
            raise PermissionDenied

    async def close(self) -> None:
        await self._channel.close()
