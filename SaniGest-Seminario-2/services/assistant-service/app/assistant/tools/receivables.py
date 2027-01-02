"""Tools about the accounts receivable."""

from collections import defaultdict
from decimal import Decimal
from typing import Any, Literal

from pydantic import Field

from app.assistant.tools.arguments import Uuid
from app.assistant.tools.base import ROWS, Args, Context, Link, Result
from app.assistant.tools.formatting import PAYMENT_METHOD_LABELS, PAYMENT_STATUS_LABELS, credited_amount, without_empty
from app.grpc.generated import receivable_pb2

MAX_ROWS = 100  # maximum the services accept


class ReceivableArgs(Args):
    estado: Literal["abiertas", "vencidas", "pago_parcial"] = "abiertas"
    cliente_id: Uuid | None = Field(default=None, description="id que devuelve buscar_clientes")
    orden: Literal["vencimiento", "mayor_saldo"] = "vencimiento"


async def fetch_receivables(context: Context, args: ReceivableArgs, size: int = ROWS):
    status = {
        "abiertas": receivable_pb2.RECEIVABLE_STATUS_FILTER_UNSPECIFIED,
        "vencidas": receivable_pb2.RECEIVABLE_STATUS_FILTER_OVERDUE,
        "pago_parcial": receivable_pb2.RECEIVABLE_STATUS_FILTER_PARTIAL,
    }[args.estado]
    sort = (
        receivable_pb2.RECEIVABLE_SORT_BALANCE_DESC
        if args.orden == "mayor_saldo"
        else receivable_pb2.RECEIVABLE_SORT_DUE_DATE_ASC
    )
    return await context.call(
        "list_receivables",
        receivable_pb2.ListReceivablesRequest(size=size, status=status, customer_id=args.cliente_id or "", sort=sort),
    )


def receivable_row(receivable) -> dict[str, Any]:
    return {
        "id": receivable.invoice_id,
        "factura": receivable.invoice_number,
        "cliente": receivable.customer_name,
        "vence": receivable.due_date,
        "saldo": receivable.balance,
        "dias_de_atraso": receivable.days_overdue,
    }


def _by_customer(response) -> dict[str, Any]:
    """Invoices grouped by customer with their balance already added up, so that the model does not add rows. If the
    query did not bring all the invoices there is no total per customer: they are returned individually."""
    if response.page.total_elements > len(response.receivables):
        return {"facturas": [receivable_row(receivable) for receivable in response.receivables[:ROWS]]}
    names, balances, rows = {}, defaultdict(Decimal), defaultdict(list)
    for index, receivable in enumerate(response.receivables):
        names[receivable.customer_id] = receivable.customer_name
        balances[receivable.customer_id] += Decimal(receivable.balance)
        if index < ROWS:
            rows[receivable.customer_id].append(
                {key: value for key, value in receivable_row(receivable).items() if key != "cliente"}
            )
    top = sorted(balances.items(), key=lambda row: row[1], reverse=True)[:ROWS]
    return {
        "clientes": [
            {"cliente": names[customer_id], "debe_en_total": str(total)}
            | ({"algunas_facturas": rows[customer_id]} if customer_id in rows else {})
            for customer_id, total in top
        ]
    }


async def list_receivables(context: Context, args: ReceivableArgs) -> Result:
    response = await fetch_receivables(context, args, MAX_ROWS)
    summary = response.summary
    query = [
        *(["status=OVERDUE"] if args.estado == "vencidas" else []),
        *([f"customerId={args.cliente_id}"] if args.cliente_id else []),
    ]
    return Result(
        {
            "moneda": "RD$",
            "facturas_encontradas": response.page.total_elements,
            "saldo_total": summary.outstanding,
            "vencido": summary.overdue,
            "por_vencer": summary.current,
            "vencido_por_antiguedad": {
                "1_a_30_dias": summary.d1_30,
                "31_a_60": summary.d31_60,
                "61_a_90": summary.d61_90,
                "mas_de_90": summary.d90_plus,
            },
            **_by_customer(response),
        },
        [Link("Ver cuentas por cobrar", "/receivables" + ("?" + "&".join(query) if query else ""))],
        empty=not response.receivables,
    )


class ReceivableDetailArgs(Args):
    factura_id: Uuid = Field(description="id que devuelven buscar_facturas o cuentas_por_cobrar")


async def receivable_detail(context: Context, args: ReceivableDetailArgs) -> Result:
    response = await context.call("get_receivable", receivable_pb2.GetReceivableRequest(invoice_id=args.factura_id))
    receivable = response.receivable
    data = {
        "moneda": "RD$",
        **receivable_row(receivable),
        "total": receivable.total,
        "cobrado": receivable.collected,
        "estado": PAYMENT_STATUS_LABELS.get(receivable.payment_status),
        **without_empty(acreditado=credited_amount(receivable)),
    }
    if context.access.allows({"PAYMENTS_READ"}):
        data["cobros"] = [
            without_empty(
                recibo=payment.number,
                fecha=payment.payment_date,
                monto=payment.amount,
                metodo=PAYMENT_METHOD_LABELS.get(payment.method),
            )
            for payment in response.payments
        ]
    return Result(data, [Link(f"Ver {receivable.invoice_number}", f"/receivables/{receivable.invoice_id}")])
