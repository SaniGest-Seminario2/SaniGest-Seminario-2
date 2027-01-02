"""Incoming gRPC interceptor: requires both identities before reaching the servicer. Fails closed.

Same order as in Java: first the service credential (``ServiceAuthenticationInterceptor``), then the user's
(``GrpcAuthenticationInterceptor``). Only the reason and the method are logged, never the token.
"""

import logging

import grpc

from app.security.tokens import CallerNotAllowed, TokenError, TokenValidator, extract_bearer_token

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
        self._open = open_methods  # e.g. the gRPC health check

    async def intercept_service(self, continuation, details: grpc.HandlerCallDetails):
        method = details.method
        if method in self._open:
            return await continuation(details)
        metadata = {key: value for key, value in (details.invocation_metadata or ())}

        service_token = extract_bearer_token(metadata.get(SERVICE_AUTHORIZATION))
        if service_token is None:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "missing-service", method)
        try:
            await self._validator.validate_service_async(service_token)
        except TokenError:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "invalid-service", method)
        except CallerNotAllowed as error:
            return self._reject(grpc.StatusCode.PERMISSION_DENIED, str(error), method)

        user_token = extract_bearer_token(metadata.get(AUTHORIZATION))
        if user_token is None:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "missing-user", method)
        try:
            await self._validator.validate_user_async(user_token)
        except TokenError:
            return self._reject(grpc.StatusCode.UNAUTHENTICATED, "invalid-user", method)

        return await continuation(details)

    @staticmethod
    def _reject(code: grpc.StatusCode, reason: str, method: str) -> grpc.RpcMethodHandler:
        log.warning("Call rejected: reason=%s, method=%s", reason, method)
        message = ("Authentication required" if code == grpc.StatusCode.UNAUTHENTICATED
                   else "Service not authorized for this operation")
        return _rejecting(code, message)
