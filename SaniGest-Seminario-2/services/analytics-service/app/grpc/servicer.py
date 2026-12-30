"""Implementation of ``sanigest.analytics.v1.AnalyticsService`` (``libraries/analytics-contract``).

Each RPC: valid range → ``REPORTS_READ`` (projection and alerts: ``INSIGHTS_READ``) in Company Service → query →
response. ``AuthenticationInterceptor``
already did the authentication (both JWTs). Errors like the Java services (``ErrorMapper``): INVALID_ARGUMENT with
a message for the client; generic PERMISSION_DENIED/UNAVAILABLE.
"""

import logging
from decimal import ROUND_HALF_UP, Decimal

import grpc
from psycopg_pool import AsyncConnectionPool

from app.clients.company_permissions import (
    CompanyPermissionClient,
    PermissionCheckUnavailable,
    PermissionDenied,
    Unauthenticated,
)
from app.config.settings import Settings
from app.grpc.generated import analytics_pb2 as pb
from app.grpc.generated import analytics_pb2_grpc
from app.queries import alerts, dashboard, income, projection
from app.queries.ranges import DateRange, InvalidRange, business_today, resolve

log = logging.getLogger(__name__)

REPORTS_READ = "REPORTS_READ"
INSIGHTS_READ = "INSIGHTS_READ"  # projection and alerts: besides the role, they require the Pro plan
DEFAULT_TOP_LIMIT = 10
MAX_TOP_LIMIT = 50
_CENT = Decimal("0.01")

_ITEM_TYPES = {pb.ITEM_TYPE_PRODUCT: "PRODUCT", pb.ITEM_TYPE_SERVICE: "SERVICE"}
_ITEM_TYPES_BACK = {v: k for k, v in _ITEM_TYPES.items()}
_PURCHASE_TYPES = {"PURCHASE": pb.PURCHASE_TYPE_PURCHASE, "EXPENSE": pb.PURCHASE_TYPE_EXPENSE,
                   "ASSET": pb.PURCHASE_TYPE_ASSET}


def money(value: Decimal) -> str:
    return str(Decimal(value).quantize(_CENT, rounding=ROUND_HALF_UP))


def amount(value: Decimal) -> str:
    """Quantity without trailing zeros ("2", "1.5")."""
    text = format(Decimal(value).normalize(), "f")
    return text


class AnalyticsServicer(analytics_pb2_grpc.AnalyticsServiceServicer):
    def __init__(self, settings: Settings, pool: AsyncConnectionPool, permissions: CompanyPermissionClient):
        self._settings = settings
        self._pool = pool
        self._permissions = permissions

    async def _authorize(self, company_id: int, start: str, end: str, context) -> DateRange:
        await self._require_company(company_id, context)
        try:
            r = resolve(start, end, timezone=self._settings.business_timezone,
                        default_days=self._settings.default_range_days, max_days=self._settings.max_range_days)
        except InvalidRange as e:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, str(e))
        await self._require(company_id, REPORTS_READ, context)
        return r

    @staticmethod
    async def _require_company(company_id: int, context) -> None:
        if company_id <= 0:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "company_id: Debe ser positivo")

    async def _require(self, company_id: int, permission: str, context) -> None:
        metadata = dict(context.invocation_metadata() or ())
        try:
            await self._permissions.require(company_id, permission, metadata["authorization"],
                                            metadata.get("x-correlation-id"))
        except PermissionDenied:
            await context.abort(grpc.StatusCode.PERMISSION_DENIED, "No tiene permiso para ver los reportes")
        except Unauthenticated:
            await context.abort(grpc.StatusCode.UNAUTHENTICATED, "Se requiere autenticación")
        except PermissionCheckUnavailable:
            log.warning("No se pudo verificar permisos con Company Service (company_id=%s)", company_id)
            await context.abort(grpc.StatusCode.UNAVAILABLE, "Servicio de empresas no disponible")

    @staticmethod
    def _range(r: DateRange) -> pb.DateRange:
        return pb.DateRange(**{"from": r.start.isoformat(), "to": r.end.isoformat()})

    async def GetSummary(self, request, context):
        r = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as conn:
            s = await dashboard.sales_totals(conn, request.company_id, r)
            p = await dashboard.purchase_totals(conn, request.company_id, r)
        average = s.total / s.count if s.count else Decimal(0)
        return pb.SummaryResponse(
            range=self._range(r),
            sales=pb.SalesTotals(count=s.count, subtotal=money(s.subtotal), discount=money(s.discount),
                                 itbis=money(s.itbis), total=money(s.total), cash=money(s.cash),
                                 credit=money(s.credit), average_ticket=money(average)),
            purchases=pb.PurchaseTotals(count=p.count, total=money(p.total), purchases=money(p.purchases),
                                        expenses=money(p.expenses), assets=money(p.assets)),
            net=money(s.total - p.total),
        )

    async def GetDailySales(self, request, context):
        r = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as conn:
            days = await dashboard.daily_sales(conn, request.company_id, r)
        return pb.DailySalesResponse(range=self._range(r), days=[
            pb.DailySales(day=d.day.isoformat(), count=d.count, total=money(d.total), cash=money(d.cash),
                          credit=money(d.credit))
            for d in days
        ])

    async def GetDailyPurchases(self, request, context):
        r = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as conn:
            days = await dashboard.daily_purchases(conn, request.company_id, r)
        return pb.DailyPurchasesResponse(range=self._range(r), days=[
            pb.DailyPurchases(day=d.day.isoformat(), type=_PURCHASE_TYPES[d.type], count=d.count,
                              total=money(d.total))
            for d in days
        ])

    async def GetIncomeStatement(self, request, context):
        r = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as conn:
            s = await income.income_statement(conn, request.company_id, r)
        return pb.IncomeStatementResponse(
            range=self._range(r), sales=money(s.sales), discounts=money(s.discounts), net_sales=money(s.net_sales),
            cost_of_sales=money(s.cost), gross_profit=money(s.gross_profit),
            expenses=[pb.ExpenseTotal(category=category, total=money(total)) for category, total in s.expenses],
            total_expenses=money(s.total_expenses), operating_profit=money(s.operating_profit),
            uncosted_sales=money(s.uncosted_sales), uncosted_products=s.uncosted_products,
        )

    async def GetSalesProjection(self, request, context):
        await self._require_company(request.company_id, context)
        await self._require(request.company_id, INSIGHTS_READ, context)
        async with self._pool.connection() as conn:
            p = await projection.sales_projection(conn, request.company_id,
                                                  business_today(self._settings.business_timezone))
        return pb.SalesProjectionResponse(
            month=self._range(p.month), as_of=p.as_of.isoformat(), actual=money(p.actual),
            projected=None if p.projected is None else money(p.projected),
            previous_month=money(p.previous_month), history_days=p.history_days,
        )

    async def GetAlerts(self, request, context):
        await self._require_company(request.company_id, context)
        await self._require(request.company_id, INSIGHTS_READ, context)
        today = business_today(self._settings.business_timezone)
        async with self._pool.connection() as conn:
            sales = await alerts.sales_check(conn, request.company_id, today)
            inactive = await alerts.inactive_customers(conn, request.company_id, today)
        drop = sales.drop
        return pb.AlertsResponse(
            as_of=today.isoformat(), sales_evaluated=sales.evaluated,
            sales_drop=drop and pb.SalesDrop(period=self._range(drop.period), total=money(drop.total),
                                             expected=money(drop.expected)),
            inactive_customer_count=inactive.count,
            inactive_customers=[
                pb.InactiveCustomer(customer_id=c.customer_id, last_purchase=c.last_purchase.isoformat(),
                                    days_since=c.days_since, usual_interval_days=c.usual_interval,
                                    total=money(c.total))
                for c in inactive.customers
            ],
        )

    async def GetTopProducts(self, request, context):
        if request.limit < 0 or request.limit > MAX_TOP_LIMIT:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, f"limit: Debe estar entre 1 y {MAX_TOP_LIMIT}")
        r = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        limit = request.limit or DEFAULT_TOP_LIMIT
        item_type = _ITEM_TYPES.get(request.item_type)
        async with self._pool.connection() as conn:
            products = await dashboard.top_products(conn, request.company_id, r, limit, item_type)
        return pb.TopProductsResponse(range=self._range(r), products=[
            pb.TopProduct(product_id=p.product_id, product_name=p.product_name,
                          item_type=_ITEM_TYPES_BACK[p.item_type], quantity=amount(p.quantity), total=money(p.total))
            for p in products
        ])
