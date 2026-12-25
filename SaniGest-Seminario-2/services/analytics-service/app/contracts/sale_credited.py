"""Espejo de ``SaleCreditedEvent`` (``billing.sale.credited`` v1, ``libraries/billing-event-contract``)."""

from datetime import date, datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID

from pydantic import Field, PositiveInt

from app.contracts.common import EventModel

EVENT_TYPE = "billing.sale.credited"


class CreditLine(EventModel):
    sale_line: PositiveInt = Field(alias="saleLine")
    quantity: Decimal
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal


class CreditData(EventModel):
    credit_note_id: UUID = Field(alias="creditNoteId")
    sale_id: UUID = Field(alias="saleId")
    company_id: PositiveInt = Field(alias="companyId")
    number: str
    credit_date: date = Field(alias="creditDate")
    subtotal: Decimal
    discount: Decimal
    itbis: Decimal
    total: Decimal
    lines: list[CreditLine] = Field(min_length=1)


class SaleCreditedEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["billing.sale.credited"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: CreditData


def parse_credit(payload: bytes | str) -> SaleCreditedEvent:
    return SaleCreditedEvent.model_validate_json(payload)
