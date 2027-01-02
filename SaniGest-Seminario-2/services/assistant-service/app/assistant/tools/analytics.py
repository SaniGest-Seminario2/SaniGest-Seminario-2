"""Tools about the trends and the result of the business."""

import asyncio
from decimal import Decimal
from typing import Annotated, Any, Literal

from pydantic import Field

from app.assistant.tools.arguments import NoArgs, Period
from app.assistant.tools.base import Context, Link, Result
from app.assistant.tools.formatting import compare_amounts, labelled_period, request_period, without_empty
from app.clients.backends import BackendDenied, BackendNotFound, BackendUnavailable
from app.grpc.generated import analytics_pb2, customer_pb2


async def daily_sales(context: Context, args: Period) -> Result:
    response = await context.call(
        "get_daily_sales", analytics_pb2.AnalyticsRangeRequest(**request_period(args.desde, args.hasta))
    )
    best = max(response.days, key=lambda day: Decimal(day.total), default=None)
    return Result({
        "moneda": "RD$", **labelled_period(args.desde, args.hasta), "dias_sin_ventas_se_omiten": True,
        "mejor_dia": best and {"dia": best.day, "total": best.total},
        "dias": [{"dia": day.day, "total": day.total, "facturas": day.count} for day in response.days],
    }, [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")], empty=not response.days)


class TopArgs(Period):
    cantidad: Annotated[int, Field(ge=1, le=20)] = 5
    tipo: Literal["todos", "productos", "servicios"] = "todos"


async def top_products(context: Context, args: TopArgs) -> Result:
    kind = {"todos": analytics_pb2.ITEM_TYPE_UNSPECIFIED, "productos": analytics_pb2.ITEM_TYPE_PRODUCT,
            "servicios": analytics_pb2.ITEM_TYPE_SERVICE}[args.tipo]
    response = await context.call("get_top_products", analytics_pb2.TopProductsRequest(
        limit=args.cantidad, item_type=kind, **request_period(args.desde, args.hasta)))
    return Result(
        {
            "moneda": "RD$",
            **labelled_period(args.desde, args.hasta),
            "orden": "de mayor a menor importe vendido",
            "productos": [
                {"nombre": product.product_name, "cantidad": product.quantity, "total": product.total}
                for product in response.products
            ],
        },
        [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")],
        empty=not response.products,
    )


async def sales_projection(context: Context, _: NoArgs) -> Result:
    projection = await context.call("get_sales_projection", analytics_pb2.SalesProjectionRequest())
    projected = projection.projected if projection.HasField("projected") else None
    return Result(
        without_empty(
            moneda="RD$",
            mes_hasta=projection.month.to,
            calculado_al=projection.as_of,
            vendido_hasta_hoy=projection.actual,
            cierre_estimado=projected,
            mes_anterior_completo=projection.previous_month,
            cambio_estimado_frente_al_mes_anterior=projected and compare_amounts(projected, projection.previous_month),
            nota=None if projected else "Hacen falta al menos 14 días de historial para estimar el cierre",
        ),
        [Link("Ver dashboard", "/dashboard")],
    )


async def load_alerts(context: Context) -> dict[str, Any]:
    response = await context.call("get_alerts", analytics_pb2.AlertsRequest())

    async def load_customer_name(customer_id: str) -> str:
        if not context.access.allows({"CUSTOMERS_READ"}):
            return "Cliente sin nombre visible"
        try:
            return (
                await context.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=customer_id))
            ).full_name
        except (BackendDenied, BackendNotFound, BackendUnavailable):
            return "Cliente no disponible"

    names = await asyncio.gather(
        *(load_customer_name(customer.customer_id) for customer in response.inactive_customers)
    )
    drop = response.sales_drop if response.HasField("sales_drop") else None
    return {
        "caida_de_ventas": drop
        and {
            "desde": getattr(drop.period, "from"),
            "hasta": drop.period.to,
            "vendido": drop.total,
            "esperado": drop.expected,
        },
        "ventas_evaluadas": response.sales_evaluated,
        "clientes_que_dejaron_de_comprar": response.inactive_customer_count,
        "principales": [
            {
                "cliente": customer_name,
                "ultima_compra": customer.last_purchase,
                "dias_sin_comprar": customer.days_since,
                "compraba_cada_dias": customer.usual_interval_days,
                "comprado_ultimo_ano": customer.total,
            }
            for customer_name, customer in zip(names, response.inactive_customers, strict=True)
        ],
    }


async def business_alerts(context: Context, _: NoArgs) -> Result:
    return Result({"moneda": "RD$", **await load_alerts(context)}, [Link("Ver dashboard", "/dashboard")])


async def period_result(context: Context, args: Period) -> Result:
    response = await context.call(
        "get_summary", analytics_pb2.AnalyticsRangeRequest(**request_period(args.desde, args.hasta))
    )
    return Result(
        {
            "moneda": "RD$",
            **labelled_period(args.desde, args.hasta),
            "ventas": response.sales.total,
            "itbis_en_ventas": response.sales.itbis,
            "compras_de_mercancia": response.purchases.purchases,
            "gastos": response.purchases.expenses,
            "activos": response.purchases.assets,
            "neto": response.net,
            "nota": "neto = ventas facturadas - (compras + gastos + activos). No es la ganancia.",
        },
        [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")],
        empty=response.sales.count == 0 and response.purchases.count == 0,
    )
