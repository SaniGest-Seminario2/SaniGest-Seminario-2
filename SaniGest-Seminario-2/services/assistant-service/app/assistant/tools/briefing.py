"""What to take care of today: it combines several tools."""

import asyncio
from typing import Any

from app.assistant.tools.analytics import load_alerts
from app.assistant.tools.arguments import NoArgs
from app.assistant.tools.base import Context, Link, Result
from app.assistant.tools.receivables import ReceivableArgs, fetch_receivables, receivable_row
from app.clients.backends import BackendDenied, BackendUnavailable
from app.grpc.generated import product_pb2


async def day_briefing(context: Context, _: NoArgs) -> Result:
    """Gathers what is pending that the user can see. A section that fails does not prevent showing the others."""
    async def load_overdue():
        response = await fetch_receivables(context, ReceivableArgs(estado="vencidas"), size=5)
        return ({"cantidad": response.page.total_elements, "saldo_vencido": response.summary.overdue,
                 "mas_antiguas": [receivable_row(receivable) for receivable in response.receivables]},
                Link("Ver facturas vencidas", "/receivables?status=OVERDUE"))

    async def load_stock():
        async def fetch(status):
            return await context.call("list_products", product_pb2.ListProductsRequest(
                size=5, stock_status=status, status=product_pb2.PRODUCT_STATUS_ACTIVE))
        out, low = await asyncio.gather(fetch(product_pb2.STOCK_STATUS_OUT_OF_STOCK),
                                        fetch(product_pb2.STOCK_STATUS_LOW))
        return (
            {
                "agotados": out.page.total_elements,
                "bajo_el_minimo": low.page.total_elements,
                "ejemplos": [
                    {"nombre": product.name, "existencias": product.current_stock, "minimo": product.min_stock}
                    for product in [*out.products, *low.products][:5]
                ],
            },
            Link("Ver productos", "/products"),
        )

    async def load_business():
        return await load_alerts(context), Link("Ver dashboard", "/dashboard")

    sections = {name: run for name, permissions, run in (
        ("facturas_vencidas", {"RECEIVABLES_READ"}, load_overdue),
        ("existencias", {"PRODUCTS_READ"}, load_stock),
        ("alertas", {"INSIGHTS_READ"}, load_business),
    ) if context.access.allows(permissions)}
    data: dict[str, Any] = {"moneda": "RD$"}
    links = []
    results = await asyncio.gather(*(run() for run in sections.values()), return_exceptions=True)
    for name, outcome in zip(sections, results, strict=True):
        if isinstance(outcome, BackendDenied | BackendUnavailable):
            data[name] = "no disponible ahora"
        elif isinstance(outcome, BaseException):
            raise outcome
        else:
            data[name], link = outcome
            links.append(link)
    return Result(data, links, empty=not sections)
