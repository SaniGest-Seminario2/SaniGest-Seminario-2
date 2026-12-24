"""Servidor gRPC real (puerto libre) + PostgreSQL real; Company Service simulado."""

import grpc
import pytest

from app.clients.company_permissions import PermissionCheckUnavailable, PermissionDenied
from app.grpc.generated import analytics_pb2 as pb
from app.grpc.generated import analytics_pb2_grpc
from app.grpc.server import create_server
from app.grpc.servicer import AnalyticsServicer
from app.messaging.consumer import handlers, process
from app.security.interceptor import AuthenticationInterceptor
from app.security.tokens import TokenValidator
from tests.fixtures import PRODUCT, SERVICE, encode, purchase, sale
from tests.tokens import SETTINGS, FakeJwks, service_token, user_token


class FakePermissions:
    def __init__(self):
        self.outcome: Exception | None = None
        self.calls: list[tuple[int, str, str]] = []

    async def require(self, company_id, permission, authorization, correlation_id=None):
        self.calls.append((company_id, permission, authorization))
        if self.outcome:
            raise self.outcome


@pytest.fixture
async def rpc(db):
    permissions = FakePermissions()
    server, port = create_server(AnalyticsServicer(SETTINGS, db, permissions),
                                 AuthenticationInterceptor(TokenValidator(SETTINGS, jwks_client=FakeJwks())), 0,
                                 host="127.0.0.1")
    await server.start()
    channel = grpc.aio.insecure_channel(f"127.0.0.1:{port}")
    yield analytics_pb2_grpc.AnalyticsServiceStub(channel), permissions, db
    await channel.close()
    await server.stop(0)


def auth(user=None, service=None):
    return [("authorization", f"Bearer {user or user_token()}"),
            ("x-service-authorization", f"Bearer {service or service_token()}"),
            ("x-correlation-id", "test-correlation")]


def req(**kw):
    return pb.AnalyticsRangeRequest(company_id=10, **{"from": "2026-12-01", "to": "2026-12-31"}, **kw)


async def seed(db):
    h = handlers(SETTINGS)
    for event in (sale(issue_date="2026-12-20"), sale(issue_date="2026-12-20", condition="CREDIT"),
                  sale(issue_date="2026-12-21"), sale(issue_date="2026-11-01"), sale(company=99)):
        await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(event))
    for kind in ("PURCHASE", "EXPENSE"):
        await process(db, h[SETTINGS.purchases_topic], SETTINGS.purchases_topic, encode(purchase(kind)))


@pytest.mark.parametrize("metadata", [
    [("authorization", f"Bearer {user_token()}")],                      # sin credencial de servicio
    auth(service=user_token()),                                         # token de usuario como servicio
    [("x-service-authorization", f"Bearer {service_token()}")],         # sin usuario
    auth(user=service_token()),                                         # token de servicio como usuario
])
async def test_requires_both_identities(rpc, metadata):
    stub, permissions, _ = rpc
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetSummary(req(), metadata=metadata)
    assert e.value.code() == grpc.StatusCode.UNAUTHENTICATED
    assert permissions.calls == []


async def test_unknown_caller_is_denied(rpc):
    stub, _, _ = rpc
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetSummary(req(), metadata=auth(service=service_token(azp="sanigest-billing-service")))
    assert e.value.code() == grpc.StatusCode.PERMISSION_DENIED


@pytest.mark.parametrize("outcome, code", [
    (PermissionDenied(), grpc.StatusCode.PERMISSION_DENIED),
    (PermissionCheckUnavailable(), grpc.StatusCode.UNAVAILABLE),
])
async def test_reports_read_is_required(rpc, outcome, code):
    stub, permissions, _ = rpc
    permissions.outcome = outcome
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetDailySales(req(), metadata=auth())
    assert e.value.code() == code
    company, permission, authorization = permissions.calls[0]
    assert (company, permission) == (10, "REPORTS_READ")
    assert authorization.startswith("Bearer ")


@pytest.mark.parametrize("request_", [
    pb.AnalyticsRangeRequest(company_id=10, **{"from": "2026-12-31", "to": "2026-12-01"}),
    pb.AnalyticsRangeRequest(company_id=10, **{"from": "ayer"}),
    pb.AnalyticsRangeRequest(company_id=0),
])
async def test_invalid_arguments(rpc, request_):
    stub, permissions, _ = rpc
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetSummary(request_, metadata=auth())
    assert e.value.code() == grpc.StatusCode.INVALID_ARGUMENT
    assert permissions.calls == []


async def test_summary_only_counts_the_company_and_range(rpc):
    stub, _, db = rpc
    await seed(db)
    r = await stub.GetSummary(req(), metadata=auth())
    assert (r.range.to, r.sales.count) == ("2026-12-31", 3)
    assert (r.sales.total, r.sales.cash, r.sales.credit) == ("7872.00", "5248.00", "2624.00")
    assert r.sales.average_ticket == "2624.00"
    assert (r.purchases.count, r.purchases.total, r.purchases.expenses) == (2, "2360.00", "1180.00")
    assert r.net == "5512.00"


async def test_empty_range_returns_zeros(rpc):
    stub, _, _ = rpc
    r = await stub.GetSummary(req(), metadata=auth())
    assert (r.sales.count, r.sales.total, r.sales.average_ticket, r.net) == (0, "0.00", "0.00", "0.00")


async def test_daily_sales_and_purchases(rpc):
    stub, _, db = rpc
    await seed(db)
    sales = await stub.GetDailySales(req(), metadata=auth())
    assert [(d.day, d.count, d.credit) for d in sales.days] == [("2026-12-20", 2, "2624.00"),
                                                                ("2026-12-21", 1, "0.00")]
    purchases = await stub.GetDailyPurchases(req(), metadata=auth())
    assert [(d.type, d.total) for d in purchases.days] == [(pb.PURCHASE_TYPE_EXPENSE, "1180.00"),
                                                          (pb.PURCHASE_TYPE_PURCHASE, "1180.00")]


async def test_top_products(rpc):
    stub, _, db = rpc
    await seed(db)
    top = await stub.GetTopProducts(pb.TopProductsRequest(company_id=10, **{"from": "2026-12-01"}, limit=5),
                                    metadata=auth())
    assert [(p.product_id, p.quantity, p.total) for p in top.products] == [(PRODUCT, "6", "6372.00"),
                                                                          (SERVICE, "3", "1500.00")]
    services = await stub.GetTopProducts(pb.TopProductsRequest(company_id=10, **{"from": "2026-12-01"},
                                                               item_type=pb.ITEM_TYPE_SERVICE), metadata=auth())
    assert [p.item_type for p in services.products] == [pb.ITEM_TYPE_SERVICE]

    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetTopProducts(pb.TopProductsRequest(company_id=10, limit=51), metadata=auth())
    assert e.value.code() == grpc.StatusCode.INVALID_ARGUMENT
