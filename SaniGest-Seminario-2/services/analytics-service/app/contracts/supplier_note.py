"""Mirror of ``SupplierNoteRecordedEvent`` (``purchasing.supplier-note.recorded`` v1).

Java contract: ``libraries/purchasing-event-contract``. It goes through the purchases topic.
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
    # Part of the ITBIS that the purchase had taken to cost. Missing in earlier events.
    extra_cost: Decimal | None = Field(default=None, alias="extraCost")


class SupplierNoteRecordedEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["purchasing.supplier-note.recorded"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: SupplierNoteData


def parse_supplier_note(payload: bytes | str) -> SupplierNoteRecordedEvent:
    return SupplierNoteRecordedEvent.model_validate_json(payload)
