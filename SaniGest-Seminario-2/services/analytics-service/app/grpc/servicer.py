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
from app.queries.ranges import DateRange, InvalidRange, business_today, resolve_range

log = logging.getLogger(__name__)

REPORTS_READ = "REPORTS_READ"
INSIGHTS_READ = "INSIGHTS_READ"  # projection and alerts: besides the role, they require the Pro plan
DEFAULT_TOP_LIMIT = 10
MAX_TOP_LIMIT = 50
_CENT = Decimal("0.01")

_ITEM_TYPES = {pb.ITEM_TYPE_PRODUCT: "PRODUCT", pb.ITEM_TYPE_SERVICE: "SERVICE"}
_ITEM_TYPES_BACK = {proto_value: item_type for item_type, proto_value in _ITEM_TYPES.items()}
_PURCHASE_TYPES = {"PURCHASE": pb.PURCHASE_TYPE_PURCHASE, "EXPENSE": pb.PURCHASE_TYPE_EXPENSE,
                   "ASSET": pb.PURCHASE_TYPE_ASSET}


def format_money(value: Decimal) -> str:
    return str(Decimal(value).quantize(_CENT, rounding=ROUND_HALF_UP))


def format_amount(value: Decimal) -> str:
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
            date_range = resolve_range(start, end, timezone=self._settings.business_timezone,
                        default_days=self._settings.default_range_days, max_days=self._settings.max_range_days)
        except InvalidRange as error:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, str(error))
        await self._require(company_id, REPORTS_READ, context)
        return date_range

    @staticmethod
    async def _require_company(company_id: int, context) -> None:
        if company_id <= 0:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "company_id: mustBePositive")

    async def _require(self, company_id: int, permission: str, context) -> None:
        metadata = dict(context.invocation_metadata() or ())
        try:
            await self._permissions.require_permission(company_id, permission, metadata["authorization"],
                                            metadata.get("x-correlation-id"))
        except PermissionDenied:
            await context.abort(grpc.StatusCode.PERMISSION_DENIED, "No permission to see the reports")
        except Unauthenticated:
            await context.abort(grpc.StatusCode.UNAUTHENTICATED, "Authentication required")
        except PermissionCheckUnavailable:
            log.warning("Could not verify permissions with Company Service (company_id=%s)", company_id)
            await context.abort(grpc.StatusCode.UNAVAILABLE, "The companies service is not available")

    @staticmethod
    def _range(date_range: DateRange) -> pb.DateRange:
        return pb.DateRange(**{"from": date_range.start.isoformat(), "to": date_range.end.isoformat()})

    async def GetSummary(self, request, context):
        date_range = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as connection:
            sales = await dashboard.sales_totals(connection, request.company_id, date_range)
            purchases = await dashboard.purchase_totals(connection, request.company_id, date_range)
        average = sales.total / sales.count if sales.count else Decimal(0)
        return pb.SummaryResponse(
            range=self._range(date_range),
            sales=pb.SalesTotals(
                count=sales.count,
                subtotal=format_money(sales.subtotal),
                discount=format_money(sales.discount),
                itbis=format_money(sales.itbis),
                total=format_money(sales.total),
                cash=format_money(sales.cash),
                credit=format_money(sales.credit),
                average_ticket=format_money(average),
            ),
            purchases=pb.PurchaseTotals(
                count=purchases.count,
                total=format_money(purchases.total),
                purchases=format_money(purchases.purchases),
                expenses=format_money(purchases.expenses),
                assets=format_money(purchases.assets),
            ),
            net=format_money(sales.total - purchases.total),
        )

    async def GetDailySales(self, request, context):
        date_range = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as connection:
            days = await dashboard.daily_sales(connection, request.company_id, date_range)
        return pb.DailySalesResponse(
            range=self._range(date_range),
            days=[
                pb.DailySales(
                    day=day.day.isoformat(),
                    count=day.count,
                    total=format_money(day.total),
                    cash=format_money(day.cash),
                    credit=format_money(day.credit),
                )
                for day in days
            ],
        )

    async def GetDailyPurchases(self, request, context):
        date_range = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as connection:
            days = await dashboard.daily_purchases(connection, request.company_id, date_range)
        return pb.DailyPurchasesResponse(range=self._range(date_range), days=[
            pb.DailyPurchases(day=day.day.isoformat(), type=_PURCHASE_TYPES[day.type], count=day.count,
                              total=format_money(day.total))
            for day in days
        ])

    async def GetIncomeStatement(self, request, context):
        date_range = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        async with self._pool.connection() as connection:
            statement = await income.income_statement(connection, request.company_id, date_range)
        return pb.IncomeStatementResponse(
            range=self._range(date_range),
            sales=format_money(statement.sales),
            discounts=format_money(statement.discounts),
            net_sales=format_money(statement.net_sales),
            cost_of_sales=format_money(statement.cost),
            gross_profit=format_money(statement.gross_profit),
            expenses=[
                pb.ExpenseTotal(category=category, total=format_money(total)) for category, total in statement.expenses
            ],
            total_expenses=format_money(statement.total_expenses),
            operating_profit=format_money(statement.operating_profit),
            uncosted_sales=format_money(statement.uncosted_sales),
            uncosted_products=statement.uncosted_products,
        )

    async def GetSalesProjection(self, request, context):
        await self._require_company(request.company_id, context)
        await self._require(request.company_id, INSIGHTS_READ, context)
        async with self._pool.connection() as connection:
            sales_projection = await projection.sales_projection(connection, request.company_id,
                                                  business_today(self._settings.business_timezone))
        return pb.SalesProjectionResponse(
            month=self._range(sales_projection.month),
            as_of=sales_projection.as_of.isoformat(),
            actual=format_money(sales_projection.actual),
            projected=None if sales_projection.projected is None else format_money(sales_projection.projected),
            previous_month=format_money(sales_projection.previous_month),
            history_days=sales_projection.history_days,
        )

    async def GetAlerts(self, request, context):
        await self._require_company(request.company_id, context)
        await self._require(request.company_id, INSIGHTS_READ, context)
        today = business_today(self._settings.business_timezone)
        async with self._pool.connection() as connection:
            sales = await alerts.sales_check(connection, request.company_id, today)
            inactive = await alerts.inactive_customers(connection, request.company_id, today)
        drop = sales.drop
        return pb.AlertsResponse(
            as_of=today.isoformat(), sales_evaluated=sales.evaluated,
            sales_drop=drop and pb.SalesDrop(period=self._range(drop.period), total=format_money(drop.total),
                                             expected=format_money(drop.expected)),
            inactive_customer_count=inactive.count,
            inactive_customers=[
                pb.InactiveCustomer(customer_id=customer.customer_id, last_purchase=customer.last_purchase.isoformat(),
                                    days_since=customer.days_since, usual_interval_days=customer.usual_interval,
                                    total=format_money(customer.total))
                for customer in inactive.customers
            ],
        )

    async def GetTopProducts(self, request, context):
        if request.limit < 0 or request.limit > MAX_TOP_LIMIT:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, f"limit: between(min=1|max={MAX_TOP_LIMIT})")
        date_range = await self._authorize(request.company_id, getattr(request, "from"), request.to, context)
        limit = request.limit or DEFAULT_TOP_LIMIT
        item_type = _ITEM_TYPES.get(request.item_type)
        async with self._pool.connection() as connection:
            products = await dashboard.top_products(connection, request.company_id, date_range, limit, item_type,
                                                    request.group_variants)
            has_variants = await dashboard.has_variants_sold(connection, request.company_id, date_range)
        return pb.TopProductsResponse(
            range=self._range(date_range),
            has_variants=has_variants,
            products=[
                pb.TopProduct(
                    product_id=product.product_id,
                    product_name=product.product_name,
                    item_type=_ITEM_TYPES_BACK[product.item_type],
                    quantity=format_amount(product.quantity),
                    total=format_money(product.total),
                )
                for product in products
            ],
        )
