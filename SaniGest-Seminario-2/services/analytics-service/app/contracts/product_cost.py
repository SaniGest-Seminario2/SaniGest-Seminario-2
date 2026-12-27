"""Espejo de ``ProductCostEvent`` (``catalog.product.cost`` v1).

Contrato Java: ``libraries/inventory-event-contract``.
"""

from datetime import datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID

from pydantic import Field, PositiveInt

from app.contracts.common import EventModel


class ProductCostData(EventModel):
    product_id: UUID = Field(alias="productId")
    company_id: PositiveInt = Field(alias="companyId")
    opening_stock: Decimal = Field(alias="openingStock", ge=0)
    unit_cost: Decimal = Field(alias="unitCost", ge=0)


class ProductCostEvent(EventModel):
    event_id: UUID = Field(alias="eventId")
    event_type: Literal["catalog.product.cost"] = Field(alias="eventType")
    event_version: Literal[1] = Field(alias="eventVersion")
    occurred_at: datetime = Field(alias="occurredAt")
    data: ProductCostData


def parse_product_cost(payload: bytes | str) -> ProductCostEvent:
    return ProductCostEvent.model_validate_json(payload)
