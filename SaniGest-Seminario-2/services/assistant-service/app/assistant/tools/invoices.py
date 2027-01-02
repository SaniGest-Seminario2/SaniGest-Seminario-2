"""Tools about the invoices."""

from typing import Annotated, Any

from pydantic import Field, model_validator

from app.assistant.tools.arguments import Uuid
from app.assistant.tools.base import ROWS, Args, Context, Link, Result
from app.assistant.tools.formatting import CONDITION_LABELS, PAYMENT_STATUS_LABELS, credited_amount, without_empty
from app.grpc.generated import customer_pb2, invoice_pb2


class InvoiceArgs(Args):
    numero: Annotated[str, Field(pattern=r"^[Ff][Aa][Cc]-\d{1,12}$")] | None = Field(
        default=None, description="Número completo, p. ej. FAC-000123")
    cliente_id: Uuid | None = Field(default=None, description="id que devuelve buscar_clientes")

    @model_validator(mode="after")
    def _one(self):
        if (self.numero is None) == (self.cliente_id is None):
            raise ValueError("indica numero o cliente_id, uno de los dos")
        return self


def _invoice_row(invoice) -> dict[str, Any]:
    draft = invoice.status == invoice_pb2.INVOICE_STATUS_DRAFT
    return without_empty(
        id=invoice.id,
        factura=invoice.number,
        cliente=invoice.customer_name,
        fecha=invoice.issue_date,
        vence=invoice.due_date,
        condicion=CONDITION_LABELS.get(invoice.payment_condition),
        total=invoice.total,
        acreditado=credited_amount(invoice),
        saldo=None if draft else invoice.balance,
        estado="borrador" if draft else PAYMENT_STATUS_LABELS.get(invoice.payment_status),
    )


async def find_invoices(context: Context, args: InvoiceArgs) -> Result:
    """No dates or totals on purpose: see the rules of the package."""
    if args.numero:
        prefix, digits = args.numero.upper().split("-")
        number = f"{prefix}-{digits.zfill(6)}"
        response = await context.call("list_invoices", invoice_pb2.ListInvoicesRequest(size=ROWS, query=number))
        found = [invoice for invoice in response.invoices if invoice.number == number]
    else:
        customer = await context.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=args.cliente_id))
        response = await context.call(
            "list_invoices", invoice_pb2.ListInvoicesRequest(size=100, query=customer.full_name[:100])
        )
        found = [invoice for invoice in response.invoices if invoice.customer_id == customer.id]
    links = [Link(f"Ver {found[0].number}", f"/invoices/{found[0].id}")] if len(found) == 1 else [
        Link("Ver facturas", "/invoices")]
    return Result({"moneda": "RD$", "facturas": [_invoice_row(invoice) for invoice in found[:ROWS]],
                   "hay_mas": len(found) > ROWS}, links if found else [], empty=not found)
