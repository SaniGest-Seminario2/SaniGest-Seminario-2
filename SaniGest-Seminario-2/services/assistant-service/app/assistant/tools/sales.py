"""Tools about the sales."""

from datetime import date
from typing import Literal

from pydantic import Field

from app.assistant.tools.arguments import ComparablePeriod, Period, Text
from app.assistant.tools.base import ROWS, Context, Link, Result
from app.assistant.tools.formatting import (
    CONDITION_LABELS,
    PAYMENT_STATUS_LABELS,
    compare_amounts,
    credited_amount,
    labelled_period,
    request_period,
    without_empty,
)
from app.grpc.generated import sale_pb2


async def _sales_totals(context: Context, start: date, end: date):
    return (await context.call("list_sales", sale_pb2.ListSalesRequest(size=1, **request_period(start, end)))).summary


async def sales_summary(context: Context, args: ComparablePeriod) -> Result:
    def view(totals, start, end):
        return {
            **labelled_period(start, end),
            "total": totals.total,
            "contado": totals.cash,
            "credito": totals.credit,
            "facturas": totals.count,
            "ticket_promedio": totals.average_ticket,
            "por_cobrar": totals.outstanding,
        }

    totals = await _sales_totals(context, args.desde, args.hasta)
    data = {"moneda": "RD$", "periodo": view(totals, args.desde, args.hasta)}
    if args.comparar_desde and args.comparar_hasta:
        previous = await _sales_totals(context, args.comparar_desde, args.comparar_hasta)
        data |= {
            "comparado_con": view(previous, args.comparar_desde, args.comparar_hasta),
            "cambio": compare_amounts(totals.total, previous.total),
        }
    return Result(data, [Link("Ver ventas", f"/sales?from={args.desde}&to={args.hasta}")],
                  empty=totals.count == 0 and "comparado_con" not in data)


class SalesListArgs(Period):
    buscar: Text | None = Field(default=None, description="Número de factura o nombre del cliente")
    orden: Literal["recientes", "mayor_importe"] = "recientes"


async def sales_list(context: Context, args: SalesListArgs) -> Result:
    sort = sale_pb2.SALE_SORT_TOTAL_DESC if args.orden == "mayor_importe" else sale_pb2.SALE_SORT_ISSUE_DATE_DESC
    response = await context.call("list_sales", sale_pb2.ListSalesRequest(
        size=ROWS, query=args.buscar or "", sort=sort, **request_period(args.desde, args.hasta)))
    return Result(
        {
            "moneda": "RD$",
            **labelled_period(args.desde, args.hasta),
            "encontradas": response.page.total_elements,
            "total_de_todas": response.summary.total,
            "ventas": [
                without_empty(
                    factura=sale.number,
                    cliente=sale.customer_name,
                    fecha=sale.issue_date,
                    total=sale.total,
                    acreditado=credited_amount(sale),
                    saldo=sale.balance,
                    condicion=CONDITION_LABELS.get(sale.payment_condition),
                    estado=PAYMENT_STATUS_LABELS.get(sale.payment_status),
                )
                for sale in response.sales
            ],
        },
        [Link("Ver ventas", f"/sales?from={args.desde}&to={args.hasta}")],
        empty=not response.sales,
    )
