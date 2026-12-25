"""Interceptor gRPC de entrada: exige las dos identidades antes de llegar al servicer. Falla cerrado.

Orden igual que en Java: primero la credencial de servicio (``ServiceAuthenticationInterceptor``), después la del
usuario (``GrpcAuthenticationInterceptor``). Solo se registran el motivo y el método, nunca el token.
"""

import logging

import grpc

from app.security.tokens import CallerNotAllowed, TokenError, TokenValidator, bearer

log = logging.getLogger(__name__)

SERVICE_AUTHORIZATION = "x-service-authorization"
AUTHORIZATION = "authorization"


def _rejecting(code: grpc.StatusCode, message: str) -> grpc.RpcMethodHandler:
    async def abort(request, context: grpc.aio.ServicerContext):
        await context.abort(code, message)

    return grpc.unary_unary_rpc_method_handler(abort)


class AuthenticationInterceptor(grpc.aio.ServerInterceptor):
    def __init__(self, validator: TokenValidator, open_methods: frozenset[str] = frozenset()):
        self._validator = validator
        self._open = open_methods  # p. ej. el health check de gRPC

    async def intercept_service(self, continuation, details: grpc.HandlerCallDetails):
        method = details.method
        if method in self._open:
            return await continuation(details)
        metadata = {k: v for k, v in (details.invocation_metadata or ())}

        service_token = bearer(metadata.get(SERVICE_AUTHORIZATION))
        if service_token is None:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "missing-service", method)
        try:
            await self._validator.validate_service_async(service_token)
        except TokenError:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "invalid-service", method)
        except CallerNotAllowed as e:
            return self._reject(grpc.StatusCode.PERMISSION_DENIED, str(e), method)

        user_token = bearer(metadata.get(AUTHORIZATION))
        if user_token is None:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "missing-user", method)
        try:
            await self._validator.validate_user_async(user_token)
        except TokenError:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "invalid-user", method)

        return await continuation(details)

    @staticmethod
    def _reject(code: grpc.StatusCode, reason: str, method: str) -> grpc.RpcMethodHandler:
        log.warning("Llamada rechazada: reason=%s, method=%s", reason, method)
        message = ("Se requiere autenticación" if code == grpc.StatusCode.UNAUTHENTICATED
                   else "Servicio no autorizado para esta operación")
        return _rejecting(code, message)
