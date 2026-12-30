"""Real gRPC server (free port) + real PostgreSQL; simulated Company Service."""

import uuid
from datetime import date, timedelta
from decimal import Decimal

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
from tests.fixtures import PRODUCT, SERVICE, credit, encode, product_cost, purchase, sale, supplier_note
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
    [("authorization", f"Bearer {user_token()}")],                      # no service credential
    auth(service=user_token()),                                         # user token as a service
    [("x-service-authorization", f"Bearer {service_token()}")],         # no user
    auth(user=service_token()),                                         # service token as a user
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


async def test_projection_and_alerts_require_the_plan_permission(rpc):
    stub, permissions, _ = rpc
    await stub.GetSalesProjection(pb.SalesProjectionRequest(company_id=10), metadata=auth())
    await stub.GetAlerts(pb.AlertsRequest(company_id=10), metadata=auth())
    assert [p for _, p, _ in permissions.calls] == ["INSIGHTS_READ"] * 2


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


async def test_sales_projection(rpc, monkeypatch):
    stub, permissions, db = rpc
    monkeypatch.setattr("app.grpc.servicer.business_today", lambda timezone: date(2026, 12, 24))
    request = pb.SalesProjectionRequest(company_id=10)
    r = await stub.GetSalesProjection(request, metadata=auth())
    assert (r.actual, r.HasField("projected"), r.history_days) == ("0.00", False, 0)

    h = handlers(SETTINGS)[SETTINGS.sales_topic]
    for i in range(24):  # one sale a day from December 1 to 24
        day = (date(2026, 12, 1) + timedelta(days=i)).isoformat()
        await process(db, h, SETTINGS.sales_topic, encode(sale(issue_date=day)))
    await process(db, h, SETTINGS.sales_topic, encode(sale(issue_date="2026-12-10", company=99)))
    r = await stub.GetSalesProjection(request, metadata=auth())
    assert (getattr(r.month, "from"), r.month.to, r.as_of) == ("2026-12-01", "2026-12-31", "2026-12-24")
    assert (r.actual, r.projected) == ("62976.00", "81344.00")  # 24 and 31 days × 2624.00
    assert (r.previous_month, r.history_days) == ("0.00", 23)

    permissions.outcome = PermissionDenied()
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetSalesProjection(request, metadata=auth())
    assert e.value.code() == grpc.StatusCode.PERMISSION_DENIED
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetSalesProjection(pb.SalesProjectionRequest(), metadata=auth())
    assert e.value.code() == grpc.StatusCode.INVALID_ARGUMENT


async def test_alerts(rpc, monkeypatch):
    stub, permissions, db = rpc
    monkeypatch.setattr("app.grpc.servicer.business_today", lambda timezone: date(2026, 12, 24))
    request = pb.AlertsRequest(company_id=10)
    r = await stub.GetAlerts(request, metadata=auth())
    assert (r.as_of, r.sales_evaluated, r.HasField("sales_drop"), r.inactive_customer_count) == (
        "2026-12-24", False, False, 0)

    stopped, regular, monthly, occasional, other = (str(uuid.UUID(int=i)) for i in range(1, 6))
    purchases = [
        *((stopped, day) for day in ("2026-10-01", "2026-10-11", "2026-10-21", "2026-10-21", "2026-10-31")),
        *((regular, day) for day in ("2026-11-20", "2026-12-01", "2026-12-10")),       # 14 days: at the limit
        *((monthly, day) for day in ("2026-08-20", "2026-09-20", "2026-10-20")),       # 65 days, buys every 30
        *((occasional, day) for day in ("2026-08-01", "2026-08-02")),                  # no habit
    ]
    h = handlers(SETTINGS)[SETTINGS.sales_topic]
    for customer, day in purchases:
        await process(db, h, SETTINGS.sales_topic, encode(sale(issue_date=day, customer=customer)))
    for day in ("2026-08-01", "2026-08-05", "2026-08-09"):
        await process(db, h, SETTINGS.sales_topic, encode(sale(issue_date=day, customer=other, company=99)))

    r = await stub.GetAlerts(request, metadata=auth())
    assert r.inactive_customer_count == 1
    c = r.inactive_customers[0]
    assert (c.customer_id, c.last_purchase, c.days_since, c.usual_interval_days, c.total) == (
        stopped, "2026-10-31", 54, 10, "13120.00")
    assert r.sales_evaluated
    # 1 recent sale (12/10) against 6 in the previous 56 days (10/15 to 12/9): 6 × 2624 × 14 / 56
    assert (getattr(r.sales_drop.period, "from"), r.sales_drop.period.to) == ("2026-12-10", "2026-12-23")
    assert (r.sales_drop.total, r.sales_drop.expected) == ("2624.00", "3936.00")

    permissions.outcome = PermissionDenied()
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetAlerts(request, metadata=auth())
    assert e.value.code() == grpc.StatusCode.PERMISSION_DENIED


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


async def test_a_credit_note_counts_on_its_own_date(rpc):
    """Invoice from November and notes from December: November does not change, even with the sale already deleted."""
    stub, _, db = rpc
    h = handlers(SETTINGS)

    async def month(start, end):
        r = await stub.GetIncomeStatement(pb.AnalyticsRangeRequest(company_id=10, **{"from": start, "to": end}),
                                          metadata=auth())
        return r.sales, r.discounts, r.net_sales, r.cost_of_sales, r.uncosted_products

    november, december = ("2026-11-01", "2026-11-30"), ("2026-12-01", "2026-12-31")
    bought = purchase(document_date="2026-11-01")
    await process(db, h[SETTINGS.purchases_topic], SETTINGS.purchases_topic, encode(bought))
    partial, full = sale(issue_date="2026-11-10"), sale(issue_date="2026-11-20")
    for event in (partial, full):
        await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(event))
    before = await month(*november)
    assert before == ("5000.00", "400.00", "4600.00", "360.00", 0)

    for note in (credit(partial["data"]["saleId"]), credit(full["data"]["saleId"], "all", number="NC-000002")):
        await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(note))
    assert await month(*november) == before
    # 3 reams at 90 and the service come back.
    assert await month(*december) == ("-3500.00", "-300.00", "-3200.00", "-270.00", 0)
    assert (await month("2026-11-01", "2026-12-31"))[:4] == ("1500.00", "100.00", "1400.00", "90.00")

    # The note that arrives before its invoice waits for it and does not count in the meantime.
    late = sale(issue_date="2026-11-25")
    await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic,
                  encode(credit(late["data"]["saleId"], "all", number="NC-000003")))
    assert (await month(*december))[0] == "-3500.00"
    await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(late))
    assert (await month(*november))[0] == "7500.00"
    assert (await month(*december))[0] == "-6000.00"


async def test_a_supplier_note_changes_the_expense_on_its_own_date(rpc):
    stub, _, db = rpc
    h = handlers(SETTINGS)
    bill, stock = purchase("EXPENSE", document_date="2026-11-10"), purchase(document_date="2026-12-01")
    for event in (bill, stock, supplier_note(bill["data"]["purchaseId"]),
                  supplier_note(stock["data"]["purchaseId"], purchase_type="PURCHASE")):
        await process(db, h[SETTINGS.purchases_topic], SETTINGS.purchases_topic, encode(event))

    november = await stub.GetIncomeStatement(
        pb.AnalyticsRangeRequest(company_id=10, **{"from": "2026-11-01", "to": "2026-11-30"}), metadata=auth())
    december = await stub.GetIncomeStatement(req(), metadata=auth())
    assert [(e.category, e.total) for e in november.expenses] == [("ELECTRICITY", "1000.00")]
    # The goods one is not an expense.
    assert [(e.category, e.total) for e in december.expenses] == [("ELECTRICITY", "-100.00")]
    assert december.operating_profit == "100.00"

    # The dashboard subtracts it from its purchase.
    summary = await stub.GetSummary(req(), metadata=auth())
    assert (summary.purchases.count, summary.purchases.total) == (1, "1062.00")


async def test_what_is_not_recovered_is_part_of_the_cost(rpc):
    """Legal tip, selective tax, other fees and ITBIS taken to cost; earlier events do not carry them."""
    stub, _, db = rpc
    h = handlers(SETTINGS)
    dinner = purchase("EXPENSE")
    dinner["data"].update(total="1280.00", extraCost="280.00")
    note = supplier_note(dinner["data"]["purchaseId"])
    note["data"]["extraCost"] = "18.00"
    # Two lines of 2 units for 180.00 and 540.00: the first one gets a quarter of the 100.00.
    stock = purchase()
    line = stock["data"]["lines"][0]
    other = {**line, "productId": str(uuid.UUID(int=8)), "subtotal": "540.00", "discount": "0.00"}
    stock["data"].update(subtotal="740.00", discount="20.00", extraCost="100.00", lines=[line, other])
    for event in (dinner, note, stock):
        await process(db, h[SETTINGS.purchases_topic], SETTINGS.purchases_topic, encode(event))
    await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(sale()))

    r = await stub.GetIncomeStatement(req(), metadata=auth())
    # 1000 + 280, minus the note's 100 + 18.
    assert [(e.category, e.total) for e in r.expenses] == [("ELECTRICITY", "1162.00")]
    units = Decimal(sale()["data"]["lines"][0]["quantity"])
    assert Decimal(r.cost_of_sales) == units * Decimal("102.50")


async def test_the_opening_stock_is_part_of_the_average_cost(rpc):
    stub, _, db = rpc
    h = handlers(SETTINGS)

    async def cost(*events):
        for topic, event in events:
            await process(db, h[topic], topic, encode(event))
        r = await stub.GetIncomeStatement(req(), metadata=auth())
        return r.cost_of_sales, r.uncosted_products

    costs, sales, purchases = SETTINGS.product_costs_topic, SETTINGS.sales_topic, SETTINGS.purchases_topic
    # Without a cost in the record it is unknown. Correcting it counts while there are no sales, or if it had none.
    assert await cost((costs, product_cost("0", "6")), (sales, sale(issue_date="2026-12-10"))) == ("0.00", 1)
    assert await cost((costs, product_cost("70", version=1))) == ("140.00", 0)
    assert await cost((costs, product_cost("999", version=2))) == ("140.00", 0)
    # 6 at 70 and 2 at 90: 75 on average for the 12/20 sale; the 12/10 one does not change.
    assert await cost((purchases, purchase(document_date="2026-12-15")),
                      (sales, sale(issue_date="2026-12-20"))) == ("290.00", 0)

    # Without initial stock: its first purchase and, if it was never bought, the record.
    product = str(uuid.UUID(int=7))
    sold = sale(issue_date="2026-12-20")
    sold["data"]["lines"][0]["productId"] = product
    assert await cost((costs, product_cost("50", product=product)),
                      (costs, product_cost("40", product=product, version=1)), (sales, sold)) == ("370.00", 0)
    bought = purchase(document_date="2026-12-25")
    bought["data"]["lines"][0]["productId"] = product
    assert await cost((purchases, bought)) == ("470.00", 0)


async def test_income_statement(rpc):
    stub, permissions, db = rpc
    h = handlers(SETTINGS)
    r = await stub.GetIncomeStatement(req(), metadata=auth())
    assert (r.net_sales, r.cost_of_sales, r.operating_profit, list(r.expenses)) == ("0.00", "0.00", "0.00", [])

    returned, never_bought = sale(issue_date="2026-12-20"), sale(issue_date="2026-12-21")
    never_bought["data"]["lines"][0]["productId"] = str(uuid.UUID(int=7))
    for event in (sale(issue_date="2026-12-10"), sale(issue_date="2026-12-20"), returned, never_bought,
                  sale(issue_date="2026-11-30"), sale(issue_date="2026-12-20", company=99)):
        await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(event))
    note = credit(returned["data"]["saleId"], "all")
    await process(db, h[SETTINGS.sales_topic], SETTINGS.sales_topic, encode(note))
    # 2 units at 90 on 12/15 and 2 at 180 on 12/18: 135 on average from 12/18. The 12/25 one does not count yet.
    second, later = purchase(document_date="2026-12-18"), purchase(document_date="2026-12-25")
    for event in (second, later):
        event["data"]["lines"][0].update(subtotal="380.00")
    rent = purchase("EXPENSE", document_date="2026-12-31")
    rent["data"].update(expenseCategory="RENT", subtotal="1500.00", discount="100.00")
    for event in (purchase(document_date="2026-12-15"), second, later, purchase("EXPENSE"), rent, purchase("ASSET"),
                  purchase("EXPENSE", document_date="2027-01-01")):
        await process(db, h[SETTINGS.purchases_topic], SETTINGS.purchases_topic, encode(event))

    r = await stub.GetIncomeStatement(req(), metadata=auth())
    assert (r.sales, r.discounts, r.net_sales) == ("7500.00", "600.00", "6900.00")
    # The 12/10 one is before any purchase: it uses the first (90). The 12/20 one, the average (135).
    assert (r.cost_of_sales, r.gross_profit) == ("450.00", "6450.00")
    assert [(e.category, e.total) for e in r.expenses] == [("RENT", "1400.00"), ("ELECTRICITY", "1000.00")]
    assert (r.total_expenses, r.operating_profit) == ("2400.00", "4050.00")
    assert (r.uncosted_sales, r.uncosted_products) == ("1800.00", 1)

    permissions.outcome = PermissionDenied()
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await stub.GetIncomeStatement(req(), metadata=auth())
    assert e.value.code() == grpc.StatusCode.PERMISSION_DENIED
    assert permissions.calls[-1][1] == "REPORTS_READ"
