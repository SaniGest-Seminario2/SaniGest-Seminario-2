"""Mirror of ``SaleRecordedEvent`` (``billing.sale.recorded`` v1, ``libraries/billing-event-contract``)."""

from datetime import date, datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID

from pydantic import Field, PositiveInt

from app.contracts.common import EventModel, PaymentCondition


class SaleLine(EventModel):
    product_id: UUID = Field(alias="productId")
    product_name: str = Field(alias="productName")
    item_type: Literal["PRODUCT", "SERVICE"] = Field(alias="itemType")
    quantity: Decimal
    unit_price: Decimal = Field(alias="unitPrice")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    # Missing in the events from before they were added.
    parent_id: UUID | None = Field(default=None, alias="parentId")
    parent_name: str | None = Field(default=None, alias="parentName")


class SaleData(EventModel):
    sale_id: UUID = Field(alias="saleId")
    company_id: PositiveInt = Field(alias="companyId")
    number: str
    issue_date: date = Field(alias="issueDate")
    due_date: date | None = Field(default=None, alias="dueDate")
    payment_condition: PaymentCondition = Field(alias="paymentCondition")
    receipt_type: Literal["CONSUMIDOR_FINAL", "CREDITO_FISCAL", "REGIMEN_ESPECIAL", "GUBERNAMENTAL"] = Field(
        alias="receiptType"
    )
    customer_id: UUID = Field(alias="customerId")
    created_by: UUID = Field(alias="createdBy")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    lines: list[SaleLine] = Field(min_length=1)


class SaleRecordedEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["billing.sale.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: SaleData


def parse_sale(payload: bytes | str) -> SaleRecordedEvent:
    return SaleRecordedEvent.model_validate_json(payload)
