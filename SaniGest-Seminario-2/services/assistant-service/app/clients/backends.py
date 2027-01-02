"""Queries to the other services. Reads only (``Get*`` or ``List*``), except counting the plan's questions.

They all carry the JWT of the user asking and the service's own credential: the service that owns the data decides
whether they can see it, just like on the screens. The list of allowed RPCs is repeated in each service's
``sanigest.security.service-auth`` (``config-data/*.yml``): adding one here requires adding it there
(``tests/unit/test_read_only.py``).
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
    """Identity used for the queries: the user asking, in the route's company."""

    company_id: int
    authorization: str
    correlation_id: str | None = None


class BackendDenied(Exception):
    """The service that owns the data denied access."""


class BackendUnauthenticated(Exception):
    """The user's JWT expired or is not valid."""


class BackendNotFound(Exception):
    pass


class BackendInvalid(Exception):
    """Rejected argument; the service's message is suitable for display."""


class BackendExhausted(Exception):
    """The plan includes no more; the service's message is suitable for display."""


class BackendUnavailable(Exception):
    pass


# RPC -> (channel, stub, method). It is the full list of what the assistant can do.
METHODS = {
    "check_permissions": ("company", company_pb2_grpc.CompanyServiceStub, "CheckPermissions"),
    # The only thing that writes: the plan's question counter. It is not a tool of the model.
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
        """Runs one of ``METHODS``. ``company_id`` always comes from ``caller``, never from the request's author."""
        request.company_id = caller.company_id
        try:
            service_token = await self._tokens.get_token()
        except ServiceTokenError:
            raise BackendUnavailable from None
        metadata = [("authorization", caller.authorization), ("x-service-authorization", f"Bearer {service_token}")]
        if caller.correlation_id:
            metadata.append(("x-correlation-id", caller.correlation_id))
        try:
            return await self._calls[name](request, metadata=metadata, timeout=self._timeout)
        except grpc.aio.AioRpcError as error:
            match error.code():
                case grpc.StatusCode.UNAUTHENTICATED:
                    raise BackendUnauthenticated from None
                case grpc.StatusCode.PERMISSION_DENIED:
                    raise BackendDenied from None
                case grpc.StatusCode.NOT_FOUND:
                    raise BackendNotFound from None
                case grpc.StatusCode.INVALID_ARGUMENT:
                    raise BackendInvalid(error.details() or "invalidValue") from None
                case grpc.StatusCode.RESOURCE_EXHAUSTED:
                    raise BackendExhausted(error.details() or "planLimitReached") from None
                case _:
                    raise BackendUnavailable from None

    async def close(self) -> None:
        for channel in self._channels.values():
            await channel.close()
