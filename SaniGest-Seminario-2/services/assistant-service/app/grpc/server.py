"""gRPC server (``grpc.aio``) with the authentication interceptor in front of all the methods."""

import grpc

from app.grpc.generated import assistant_pb2_grpc
from app.grpc.servicer import AssistantServicer
from app.security.interceptor import AuthenticationInterceptor


def create_server(servicer: AssistantServicer, interceptor: AuthenticationInterceptor, port: int,
                  host: str = "0.0.0.0") -> tuple[grpc.aio.Server, int]:
    """Returns the server (not started) and the real port (``port=0`` picks a free one, useful in tests)."""
    server = grpc.aio.server(interceptors=[interceptor])
    assistant_pb2_grpc.add_AssistantServiceServicer_to_server(servicer, server)
    bound = server.add_insecure_port(f"{host}:{port}")
    return server, bound
