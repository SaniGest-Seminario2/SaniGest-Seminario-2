"""How the data of the services is written for the model."""

from datetime import date
from decimal import ROUND_HALF_UP, Decimal
from typing import Any

from app.grpc.generated import invoice_pb2, movement_pb2, product_pb2

CONDITION_LABELS = {
    invoice_pb2.INVOICE_PAYMENT_CONDITION_CASH: "contado",
    invoice_pb2.INVOICE_PAYMENT_CONDITION_CREDIT: "crédito",
}
PAYMENT_STATUS_LABELS = {
    invoice_pb2.INVOICE_PAYMENT_STATUS_PAID: "pagada",
    invoice_pb2.INVOICE_PAYMENT_STATUS_PENDING: "pendiente",
    invoice_pb2.INVOICE_PAYMENT_STATUS_PARTIAL: "pago parcial",
}
STOCK_LABELS = {
    product_pb2.STOCK_STATUS_AVAILABLE: "disponible",
    product_pb2.STOCK_STATUS_AT_MINIMUM: "en el mínimo",
    product_pb2.STOCK_STATUS_LOW: "bajo",
    product_pb2.STOCK_STATUS_OUT_OF_STOCK: "agotado",
}
PAYMENT_METHOD_LABELS = {
    invoice_pb2.PAYMENT_METHOD_CASH: "efectivo",
    invoice_pb2.PAYMENT_METHOD_TRANSFER: "transferencia",
    invoice_pb2.PAYMENT_METHOD_CARD: "tarjeta",
    invoice_pb2.PAYMENT_METHOD_CHECK: "cheque",
}
MOVEMENT_TYPE_LABELS = {
    movement_pb2.MOVEMENT_TYPE_INCOME: "ingreso",
    movement_pb2.MOVEMENT_TYPE_EXPENSE: "egreso",
    movement_pb2.MOVEMENT_TYPE_INTERNAL_TRANSFER: "transferencia interna",
}


def without_empty(**values) -> dict[str, Any]:
    """Removes what is empty: a field the service omitted because of permissions must not look like a zero."""
    return {key: value for key, value in values.items() if value not in ("", None)}


def compare_amounts(current: str, previous: str) -> dict[str, Any]:
    now, before = Decimal(current), Decimal(previous)
    cent = Decimal("0.01")
    percent = str(((now - before) / abs(before) * 100).quantize(Decimal("0.1"), ROUND_HALF_UP)) if before else None
    return without_empty(diferencia=str((now - before).quantize(cent)), variacion_porcentual=percent)


def labelled_period(start: date, end: date) -> dict[str, str]:
    return {"desde": start.isoformat(), "hasta": end.isoformat()}


def request_period(start: date, end: date) -> dict[str, str]:
    """The protos' ``from``/``to`` fields (``from`` is a reserved word in Python)."""
    return {"from": start.isoformat(), "to": end.isoformat()}


def credited_amount(row) -> str | None:
    """The invoice's credit notes, if it has any: without them, a 0 balance would look collected."""
    return row.credited if Decimal(row.credited or "0") else None
