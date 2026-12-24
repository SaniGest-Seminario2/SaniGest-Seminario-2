"""Servidor gRPC (``grpc.aio``) con el interceptor de autenticación delante de todos los métodos."""

import grpc

from app.grpc.generated import analytics_pb2_grpc
from app.grpc.servicer import AnalyticsServicer
from app.security.interceptor import AuthenticationInterceptor


def create_server(servicer: AnalyticsServicer, interceptor: AuthenticationInterceptor, port: int,
                  host: str = "0.0.0.0") -> tuple[grpc.aio.Server, int]:
    """Devuelve el servidor (sin arrancar) y el puerto real (``port=0`` elige uno libre, útil en tests)."""
    server = grpc.aio.server(interceptors=[interceptor])
    analytics_pb2_grpc.add_AnalyticsServiceServicer_to_server(servicer, server)
    bound = server.add_insecure_port(f"{host}:{port}")
    return server, bound
