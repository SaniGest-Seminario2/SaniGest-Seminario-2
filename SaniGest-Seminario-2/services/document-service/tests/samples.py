"""Data of each template. The invoice is the golden case of the TODO: 2 laptops at 45,000 and 2 mice at 900."""

import base64
import copy
import io

from PIL import Image


def _logo() -> str:
    output = io.BytesIO()
    Image.new("RGB", (120, 48), "#153c5d").save(output, "PNG")
    return "data:image/png;base64," + base64.b64encode(output.getvalue()).decode()


ISSUER = {"name": "Tecno Caribe", "legalName": "Tecno Caribe SRL", "taxId": "131234567", "email": "ventas@tecno.test",
          "address": "Av. Winston Churchill 25, Santo Domingo, Distrito Nacional", "logo": _logo()}
CUSTOMER = {"name": "Distribuidora ABC", "taxId": "101000001", "address": "Calle Duarte 10, Santiago"}
_LINES = [
    {"description": "Laptop 14\"", "quantity": "2", "unit": "UNIT", "unitPrice": "45000.00", "itbisRate": "18.00",
     "subtotal": "90000.00", "itbis": "16200.00", "total": "106200.00"},
    {"description": "Mouse inalámbrico", "quantity": "2", "unit": "UNIT", "unitPrice": "900.00", "itbisRate": "18.00",
     "subtotal": "1800.00", "itbis": "324.00", "total": "2124.00"},
]
_TOTALS = {"subtotal": "91800.00", "itbis": "16524.00", "total": "108324.00"}
_SALE = {"issuer": ISSUER, "issueDate": "2026-12-30", "lines": _LINES, "totals": _TOTALS}

INVOICE = {**_SALE, "customer": CUSTOMER, "number": "FAC-000021", "receiptType": "CREDITO_FISCAL",
           "ncf": "E310000000021", "ncfExpiresOn": "2027-12-31", "dueDate": "2027-01-29", "paymentCondition": "CREDIT",
           "notes": "Entregar en el almacén.\nPreguntar por Ana.",
           "electronic": {"securityCode": "aB3dE6", "qrUrl": "https://ecf.example.test/consulta?rnc=131234567&e=21",
                          "signedAt": "2026-12-30T17:05:00Z", "simulated": True}}
QUOTE = {**_SALE, "customer": CUSTOMER, "number": "COT-000007", "validUntil": "2027-01-15"}
PURCHASE_ORDER = {**_SALE, "supplier": CUSTOMER, "number": "OC-000003", "expectedOn": "2027-01-10",
                  "paymentCondition": "CREDIT"}
STATEMENT = {
    "issuer": ISSUER, "customer": CUSTOMER, "start": "2026-12-01", "end": "2026-12-31", "openingBalance": "1000.00",
    "movements": [
        {"day": "2026-12-05", "type": "INVOICE", "number": "FAC-000019", "dueDate": "2027-01-04", "charge": "500.00",
         "balance": "1500.00"},
        {"day": "2026-12-20", "type": "PAYMENT", "number": "REC-000004", "credit": "1200.00", "balance": "300.00"},
    ],
    "closingBalance": "300.00",
    "aging": [{"range": "CURRENT", "amount": "300.00"}, {"range": "D1_30", "amount": "0.00"},
              {"range": "D90_PLUS", "amount": "0.00"}],
}
REPORT_TABLE = {
    "issuer": ISSUER, "title": "Ventas por producto", "subtitle": "Todas las sucursales", "notice": "Borrador",
    "start": "2026-12-01", "end": "2026-12-31",
    "columns": [{"label": "Producto"}, {"label": "Última venta", "kind": "DATE"},
                {"label": "Cantidad", "kind": "QUANTITY"}, {"label": "Margen", "kind": "PERCENT"},
                {"label": "Facturas", "kind": "INTEGER"}, {"label": "Total", "kind": "MONEY"}],
    "rows": [["Laptop", "2026-12-30", "2.5", "22.22", "1200", "106200.00"],
             ["Mouse", None, "2", "10", "1", "-2124.00"]],
    "totals": ["Total", None, None, None, "1201", "104076.00"],
}
SAMPLES = {"INVOICE": INVOICE, "QUOTE": QUOTE, "PURCHASE_ORDER": PURCHASE_ORDER, "STATEMENT": STATEMENT,
           "REPORT_TABLE": REPORT_TABLE}


def changed(sample: dict, **values) -> dict:
    return {**copy.deepcopy(sample), **values}


def long_report(rows: int) -> dict:
    return changed(REPORT_TABLE, rows=[["Laptop", "2026-12-30", "1", "1", "1", "1.00"]] * rows, totals=None)
