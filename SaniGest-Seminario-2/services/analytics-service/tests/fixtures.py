"""Payloads de ejemplo con la misma forma JSON que serializa Jackson desde los records de Java."""

import json
import uuid

COMPANY = 10
CUSTOMER = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
ACTOR = "16e6b328-d953-4ebc-a277-c301a0ac182d"
PRODUCT = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
SERVICE = "9b2d5c1a-6e3f-4a8b-9c0d-1e2f3a4b5c6d"
SUPPLIER = "5d1f2a3b-4c5d-4e6f-8a9b-0c1d2e3f4a5b"


def sale(sale_id: str | None = None, *, event_id: str | None = None, issue_date: str = "2026-12-20",
         condition: str = "CASH", company: int = COMPANY, customer: str = CUSTOMER) -> dict:
    sale_id = sale_id or str(uuid.uuid4())
    return {
        "eventId": event_id or str(uuid.uuid5(uuid.NAMESPACE_URL, "sale:" + sale_id)),
        "eventType": "billing.sale.recorded",
        "eventVersion": 1,
        "occurredAt": "2026-12-20T14:30:00Z",
        "aggregateType": "SALES_INVOICE",
        "aggregateId": sale_id,
        "data": {
            "saleId": sale_id,
            "companyId": company,
            "number": "FAC-000001",
            "issueDate": issue_date,
            "dueDate": None if condition == "CASH" else "2027-01-19",
            "paymentCondition": condition,
            "receiptType": "CONSUMIDOR_FINAL",
            "customerId": customer,
            "createdBy": ACTOR,
            "subtotal": "2500.00",
            "discount": "200.00",
            "itbis": "324.00",
            "total": "2624.00",
            "lines": [
                {"productId": PRODUCT, "productName": "Resma papel carta", "itemType": "PRODUCT", "quantity": "2",
                 "unitPrice": "1000", "subtotal": "2000.00", "discount": "200.00", "itbis": "324.00",
                 "total": "2124.00"},
                {"productId": SERVICE, "productName": "Instalación", "itemType": "SERVICE", "quantity": "1",
                 "unitPrice": "500", "subtotal": "500.00", "discount": "0.00", "itbis": "0.00", "total": "500.00"},
            ],
        },
    }


def credit(sale_id: str, quantity: str = "1", *, number: str = "NC-000001") -> dict:
    """Devuelve ``quantity`` de las 2 resmas de :func:`sale`; con ``"all"``, la venta entera."""
    note_id = str(uuid.uuid4())
    part = {"1": ("1000.00", "100.00", "162.00", "1062.00"), "2": ("2000.00", "200.00", "324.00", "2124.00")}
    keys = ("subtotal", "discount", "itbis", "total")
    lines = [{"saleLine": 1, "quantity": "2" if quantity == "all" else quantity,
              **dict(zip(keys, part["2" if quantity == "all" else quantity], strict=True))}]
    totals = lines[0]
    if quantity == "all":
        lines.append({"saleLine": 2, "quantity": "1", "subtotal": "500.00", "discount": "0.00", "itbis": "0.00",
                      "total": "500.00"})
        totals = dict(zip(keys, ("2500.00", "200.00", "324.00", "2624.00"), strict=True))
    return {
        "eventId": str(uuid.uuid5(uuid.NAMESPACE_URL, "credit:" + note_id)),
        "eventType": "billing.sale.credited",
        "eventVersion": 1,
        "occurredAt": "2026-12-22T14:30:00Z",
        "aggregateType": "SALES_INVOICE",
        "aggregateId": sale_id,
        "data": {"creditNoteId": note_id, "saleId": sale_id, "companyId": COMPANY, "number": number,
                 "creditDate": "2026-12-22", **{k: totals[k] for k in keys}, "lines": lines},
    }


def purchase(kind: str = "PURCHASE", purchase_id: str | None = None, *, document_date: str = "2026-12-20") -> dict:
    purchase_id = purchase_id or str(uuid.uuid4())
    lines = {
        "PURCHASE": [{"productId": PRODUCT, "productName": "Papel bond carta", "description": None, "quantity": "2",
                      "unitCost": "100", "subtotal": "200.00", "discount": "20.00", "itbis": "32.40",
                      "total": "212.40"}],
        "ASSET": [{"productId": None, "productName": None, "description": "Escritorio de oficina", "quantity": "1",
                   "unitCost": "500", "subtotal": "500.00", "discount": "0.00", "itbis": "90.00", "total": "590.00"}],
        "EXPENSE": [],
    }[kind]
    return {
        "eventId": str(uuid.uuid5(uuid.NAMESPACE_URL, "purchase:" + purchase_id)),
        "eventType": "purchasing.purchase.recorded",
        "eventVersion": 1,
        "occurredAt": "2026-12-20T15:00:00Z",
        "aggregateType": "PURCHASE",
        "aggregateId": purchase_id,
        "data": {
            "purchaseId": purchase_id,
            "companyId": COMPANY,
            "number": "COM-000001",
            "type": kind,
            "documentDate": document_date,
            "dueDate": None,
            "paymentCondition": "CASH",
            "receptionStatus": "COMPLETE" if kind == "PURCHASE" else None,
            "supplierId": SUPPLIER,
            "expenseCategory": "ELECTRICITY" if kind == "EXPENSE" else None,
            "assetCategory": "FURNITURE" if kind == "ASSET" else None,
            "createdBy": ACTOR,
            "subtotal": "1000.00",
            "discount": "0.00",
            "itbis": "180.00",
            "total": "1180.00",
            "lines": lines,
        },
    }


def supplier_note(purchase_id: str, kind: str = "CREDIT", *, purchase_type: str = "EXPENSE",
                  note_date: str = "2026-12-22") -> dict:
    """Nota de un proveedor por 100.00 + 18.00 de ITBIS."""
    note_id = str(uuid.uuid4())
    return {
        "eventId": str(uuid.uuid5(uuid.NAMESPACE_URL, "supplier-note:" + note_id)),
        "eventType": "purchasing.supplier-note.recorded",
        "eventVersion": 1,
        "occurredAt": "2026-12-22T15:00:00Z",
        "aggregateType": "PURCHASE",
        "aggregateId": purchase_id,
        "data": {"noteId": note_id, "purchaseId": purchase_id, "companyId": COMPANY, "number": "NPR-000001",
                 "kind": kind, "noteDate": note_date, "purchaseType": purchase_type,
                 "expenseCategory": "ELECTRICITY" if purchase_type == "EXPENSE" else None,
                 "net": "100.00", "itbis": "18.00", "total": "118.00"},
    }


def product_cost(unit_cost: str, opening_stock: str = "0", *, product: str = PRODUCT, version: int = 0) -> dict:
    return {
        "eventId": str(uuid.uuid5(uuid.NAMESPACE_URL, f"product-cost:{product}:{version}")),
        "eventType": "catalog.product.cost",
        "eventVersion": 1,
        "occurredAt": "2026-12-01T12:00:00Z",
        "data": {"productId": product, "companyId": COMPANY, "openingStock": opening_stock, "unitCost": unit_cost},
    }


def encode(payload: dict) -> bytes:
    return json.dumps(payload).encode()
