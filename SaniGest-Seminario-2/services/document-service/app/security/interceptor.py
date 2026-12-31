"""Incoming gRPC interceptor: requires the calling service's credential before reaching the servicer. Fails closed.

Only the reason and the method are logged, never the token.
"""

import logging

import grpc

from app.security.tokens import CallerNotAllowed, ServiceTokenValidator, TokenError, bearer

log = logging.getLogger(__name__)

SERVICE_AUTHORIZATION = "x-service-authorization"


class ServiceAuthenticationInterceptor(grpc.aio.ServerInterceptor):
    def __init__(self, validator: ServiceTokenValidator):
        self._validator = validator

    async def intercept_service(self, continuation, details: grpc.HandlerCallDetails):
        metadata = dict(details.invocation_metadata or ())
        token = bearer(metadata.get(SERVICE_AUTHORIZATION))
        if token is None:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "missing-service", details.method)
        try:
            await self._validator.validate_async(token)
        except TokenError:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "invalid-service", details.method)
        except CallerNotAllowed as e:
            return self._reject(grpc.StatusCode.PERMISSION_DENIED, str(e), details.method)
        return await continuation(details)

    @staticmethod
    def _reject(code: grpc.StatusCode, reason: str, method: str) -> grpc.RpcMethodHandler:
        log.warning("Call rejected: reason=%s, method=%s", reason, method)
        message = ("Se requiere autenticación" if code == grpc.StatusCode.UNAUTHENTICATED
                   else "Servicio no autorizado para esta operación")

        async def abort(request, context: grpc.aio.ServicerContext):
            await context.abort(code, message)

        return grpc.unary_unary_rpc_method_handler(abort)
