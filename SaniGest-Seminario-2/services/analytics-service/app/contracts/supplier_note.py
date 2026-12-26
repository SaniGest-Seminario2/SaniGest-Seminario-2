"""Espejo de ``SupplierNoteRecordedEvent`` (``purchasing.supplier-note.recorded`` v1).

Contrato Java: ``libraries/purchasing-event-contract``. Va por el topic de compras.
"""

from datetime import date, datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID

from pydantic import Field, PositiveInt

from app.contracts.common import EventModel

EVENT_TYPE = "purchasing.supplier-note.recorded"


class SupplierNoteData(EventModel):
    note_id: UUID = Field(alias="noteId")
    purchase_id: UUID = Field(alias="purchaseId")
    company_id: PositiveInt = Field(alias="companyId")
    number: str
    kind: Literal["CREDIT", "DEBIT"]
    note_date: date = Field(alias="noteDate")
    purchase_type: Literal["PURCHASE", "EXPENSE", "ASSET"] = Field(alias="purchaseType")
    expense_category: str | None = Field(default=None, alias="expenseCategory")
    net: Decimal
    itbis: Decimal
    total: Decimal
    # Parte del ITBIS que la compra había llevado al costo. Falta en los eventos anteriores.
    extra_cost: Decimal | None = Field(default=None, alias="extraCost")


class SupplierNoteRecordedEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["purchasing.supplier-note.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: SupplierNoteData


def parse_supplier_note(payload: bytes | str) -> SupplierNoteRecordedEvent:
    return SupplierNoteRecordedEvent.model_validate_json(payload)
