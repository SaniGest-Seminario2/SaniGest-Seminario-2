"""Contratos de entrada, espejo de los records de Java:

- ``libraries/billing-event-contract`` → ``SaleRecordedEvent`` (``billing.sale.recorded`` v1)
- ``libraries/purchasing-event-contract`` → ``PurchaseRecordedEvent`` (``purchasing.purchase.recorded`` v1)

Importes y cantidades llegan como texto decimal y se convierten a ``Decimal`` (nunca ``float``). Los campos
desconocidos se ignoran: un productor más nuevo puede añadir campos sin romper al consumidor.
"""

from datetime import date, datetime
from decimal import Decimal
from enum import StrEnum
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, PositiveInt


class _Model(BaseModel):
    model_config = ConfigDict(extra="ignore", frozen=True)


class PaymentCondition(StrEnum):
    CASH = "CASH"
    CREDIT = "CREDIT"


# --- Ventas -------------------------------------------------------------------------------------------------------


class SaleLine(_Model):
    product_id: UUID = Field(alias="productId")
    product_name: str = Field(alias="productName")
    item_type: Literal["PRODUCT", "SERVICE"] = Field(alias="itemType")
    quantity: Decimal
    unit_price: Decimal = Field(alias="unitPrice")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal


class SaleData(_Model):
    sale_id: UUID = Field(alias="saleId")
    company_id: PositiveInt = Field(alias="companyId")
    number: str
    issue_date: date = Field(alias="issueDate")
    due_date: date | None = Field(default=None, alias="dueDate")
    payment_condition: PaymentCondition = Field(alias="paymentCondition")
    receipt_type: Literal["CONSUMIDOR_FINAL", "CREDITO_FISCAL"] = Field(alias="receiptType")
    customer_id: UUID = Field(alias="customerId")
    created_by: UUID = Field(alias="createdBy")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    lines: list[SaleLine] = Field(min_length=1)


class SaleRecordedEvent(_Model):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["billing.sale.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: SaleData


# --- Compras ------------------------------------------------------------------------------------------------------


class PurchaseLine(_Model):
    product_id: UUID | None = Field(default=None, alias="productId")
    product_name: str | None = Field(default=None, alias="productName")
    description: str | None = None
    quantity: Decimal
    unit_cost: Decimal = Field(alias="unitCost")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal


class PurchaseData(_Model):
    purchase_id: UUID = Field(alias="purchaseId")
    company_id: PositiveInt = Field(alias="companyId")
    number: str
    type: Literal["PURCHASE", "EXPENSE", "ASSET"]
    document_date: date = Field(alias="documentDate")
    due_date: date | None = Field(default=None, alias="dueDate")
    payment_condition: PaymentCondition = Field(alias="paymentCondition")
    reception_status: Literal["PENDING", "PARTIAL", "COMPLETE"] | None = Field(default=None, alias="receptionStatus")
    supplier_id: UUID = Field(alias="supplierId")
    expense_category: str | None = Field(default=None, alias="expenseCategory")
    asset_category: str | None = Field(default=None, alias="assetCategory")
    created_by: UUID = Field(alias="createdBy")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    lines: list[PurchaseLine] = Field(default_factory=list)


class PurchaseRecordedEvent(_Model):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["purchasing.purchase.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: PurchaseData


def parse_sale(payload: bytes | str) -> SaleRecordedEvent:
    return SaleRecordedEvent.model_validate_json(payload)


def parse_purchase(payload: bytes | str) -> PurchaseRecordedEvent:
    return PurchaseRecordedEvent.model_validate_json(payload)
