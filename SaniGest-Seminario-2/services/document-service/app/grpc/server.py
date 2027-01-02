"""gRPC server (``grpc.aio``) with the authentication interceptor in front of all the methods."""

import grpc

from app.grpc.generated import document_pb2_grpc
from app.grpc.servicer import DocumentServicer
from app.security.interceptor import ServiceAuthenticationInterceptor

# Above the data limit: whoever exceeds it gets this service's message and not gRPC's.
_MAX_REQUEST_BYTES = 16 * 1024 * 1024


def create_server(servicer: DocumentServicer, interceptor: ServiceAuthenticationInterceptor, port: int,
                  host: str = "0.0.0.0") -> tuple[grpc.aio.Server, int]:
    """Returns the server (not started) and the real port (``port=0`` picks a free one, useful in tests)."""
    server = grpc.aio.server(interceptors=[interceptor],
                             options=[("grpc.max_receive_message_length", _MAX_REQUEST_BYTES)])
    document_pb2_grpc.add_DocumentServiceServicer_to_server(servicer, server)
    bound = server.add_insecure_port(f"{host}:{port}")
    return server, bound
