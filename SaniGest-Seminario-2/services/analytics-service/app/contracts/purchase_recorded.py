"""Espejo de ``PurchaseRecordedEvent`` (``purchasing.purchase.recorded`` v1).

Contrato Java: ``libraries/purchasing-event-contract``.
"""

from datetime import date, datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID

from pydantic import Field, PositiveInt

from app.contracts.common import EventModel, PaymentCondition


class PurchaseLine(EventModel):
    product_id: UUID | None = Field(default=None, alias="productId")
    product_name: str | None = Field(default=None, alias="productName")
    description: str | None = None
    quantity: Decimal
    unit_cost: Decimal = Field(alias="unitCost")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal


class PurchaseData(EventModel):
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
    # Selectivo, otras tasas, propina legal e ITBIS llevado al costo. Falta en los eventos anteriores.
    extra_cost: Decimal | None = Field(default=None, alias="extraCost")


class PurchaseRecordedEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["purchasing.purchase.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: PurchaseData


def parse_purchase(payload: bytes | str) -> PurchaseRecordedEvent:
    return PurchaseRecordedEvent.model_validate_json(payload)
