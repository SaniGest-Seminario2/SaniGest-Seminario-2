"""Common base of the input contracts.

Amounts and quantities arrive as decimal text and are converted to ``Decimal`` (never ``float``). Unknown
fields are ignored: a newer producer can add fields without breaking the consumer.
"""

from enum import StrEnum

from pydantic import BaseModel, ConfigDict


class EventModel(BaseModel):
    model_config = ConfigDict(extra="ignore", frozen=True)


class PaymentCondition(StrEnum):
    CASH = "CASH"
    CREDIT = "CREDIT"
