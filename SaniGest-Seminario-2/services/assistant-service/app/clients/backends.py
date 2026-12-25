"""Consultas a los demás servicios. Solo lecturas (``Get*`` o ``List*``), salvo contar las preguntas del plan.

Todas llevan el JWT del usuario que pregunta y la credencial propia del servicio: quien decide si puede ver el dato es
el servicio dueño, igual que en las pantallas. La lista de RPC admitidos se repite en ``sanigest.security.service-auth``
de cada servicio (``config-data/*.yml``): añadir uno aquí exige añadirlo allí (``tests/unit/test_read_only.py``).
"""

from dataclasses import dataclass

import grpc

from app.clients.service_token import ServiceTokenError, ServiceTokenProvider
from app.config.settings import Settings
from app.grpc.generated import (
    analytics_pb2_grpc,
    company_pb2_grpc,
    customer_pb2_grpc,
    invoice_pb2_grpc,
    movement_pb2_grpc,
    product_pb2_grpc,
    receivable_pb2_grpc,
    sale_pb2_grpc,
)


@dataclass(frozen=True)
class Caller:
    """Identidad con la que se consulta: el usuario que pregunta, en la empresa de la ruta."""

    company_id: int
    authorization: str
    correlation_id: str | None = None


class BackendDenied(Exception):
    """El servicio dueño del dato denegó el acceso."""


class BackendUnauthenticated(Exception):
    """El JWT del usuario venció o no es válido."""


class BackendNotFound(Exception):
    pass


class BackendInvalid(Exception):
    """Argumento rechazado; el mensaje del servicio es apto para mostrar."""


class BackendExhausted(Exception):
    """El plan no incluye más; el mensaje del servicio es apto para mostrar."""


class BackendUnavailable(Exception):
    pass


# RPC -> (canal, stub, método). Es la lista completa de lo que el asistente puede hacer.
METHODS = {
    "check_permissions": ("company", company_pb2_grpc.CompanyServiceStub, "CheckPermissions"),
    # Lo único que escribe: el contador de preguntas del plan. No es una herramienta del modelo.
    "use_question": ("company", company_pb2_grpc.CompanyServiceStub, "UseAssistantQuestion"),
    "return_question": ("company", company_pb2_grpc.CompanyServiceStub, "ReturnAssistantQuestion"),
    "get_customer": ("customer", customer_pb2_grpc.CustomerServiceStub, "GetCustomer"),
    "list_customers": ("customer", customer_pb2_grpc.CustomerServiceStub, "ListCustomers"),
    "get_product": ("catalog", product_pb2_grpc.ProductServiceStub, "GetProduct"),
    "list_products": ("catalog", product_pb2_grpc.ProductServiceStub, "ListProducts"),
    "list_invoices": ("billing", invoice_pb2_grpc.InvoiceServiceStub, "ListInvoices"),
    "list_receivables": ("billing", receivable_pb2_grpc.ReceivableServiceStub, "ListReceivables"),
    "get_receivable": ("billing", receivable_pb2_grpc.ReceivableServiceStub, "GetReceivable"),
    "list_sales": ("billing", sale_pb2_grpc.SaleServiceStub, "ListSales"),
    "list_movements": ("billing", movement_pb2_grpc.MovementServiceStub, "ListMovements"),
    "get_summary": ("analytics", analytics_pb2_grpc.AnalyticsServiceStub, "GetSummary"),
    "get_daily_sales": ("analytics", analytics_pb2_grpc.AnalyticsServiceStub, "GetDailySales"),
    "get_top_products": ("analytics", analytics_pb2_grpc.AnalyticsServiceStub, "GetTopProducts"),
    "get_sales_projection": ("analytics", analytics_pb2_grpc.AnalyticsServiceStub, "GetSalesProjection"),
    "get_alerts": ("analytics", analytics_pb2_grpc.AnalyticsServiceStub, "GetAlerts"),
}


class Backends:
    def __init__(self, settings: Settings, tokens: ServiceTokenProvider):
        self._tokens = tokens
        self._timeout = settings.backend_timeout
        self._channels = {
            "company": grpc.aio.insecure_channel(settings.company_grpc_target),
            "customer": grpc.aio.insecure_channel(settings.customer_grpc_target),
            "catalog": grpc.aio.insecure_channel(settings.catalog_grpc_target),
            "billing": grpc.aio.insecure_channel(settings.billing_grpc_target),
            "analytics": grpc.aio.insecure_channel(settings.analytics_grpc_target),
        }
        self._calls = {name: getattr(stub(self._channels[channel]), method)
                       for name, (channel, stub, method) in METHODS.items()}

    async def call(self, name: str, request, caller: Caller):
        """Ejecuta uno de ``METHODS``. ``company_id`` sale siempre de ``caller``, nunca de quien arma la solicitud."""
        request.company_id = caller.company_id
        try:
            service_token = await self._tokens.token()
        except ServiceTokenError:
            raise BackendUnavailable from None
        metadata = [("authorization", caller.authorization), ("x-service-authorization", f"Bearer {service_token}")]
        if caller.correlation_id:
            metadata.append(("x-correlation-id", caller.correlation_id))
        try:
            return await self._calls[name](request, metadata=metadata, timeout=self._timeout)
        except grpc.aio.AioRpcError as e:
            match e.code():
                case grpc.StatusCode.UNAUTHENTICATED:
                    raise BackendUnauthenticated from None
                case grpc.StatusCode.PERMISSION_DENIED:
                    raise BackendDenied from None
                case grpc.StatusCode.NOT_FOUND:
                    raise BackendNotFound from None
                case grpc.StatusCode.INVALID_ARGUMENT:
                    raise BackendInvalid(e.details() or "Dato inválido") from None
                case grpc.StatusCode.RESOURCE_EXHAUSTED:
                    raise BackendExhausted(e.details() or "Se alcanzó el límite del plan") from None
                case _:
                    raise BackendUnavailable from None

    async def close(self) -> None:
        for channel in self._channels.values():
            await channel.close()
