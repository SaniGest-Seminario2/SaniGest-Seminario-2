"""Base común de los contratos de entrada.

Importes y cantidades llegan como texto decimal y se convierten a ``Decimal`` (nunca ``float``). Los campos
desconocidos se ignoran: un productor más nuevo puede añadir campos sin romper al consumidor.
"""

from enum import StrEnum

from pydantic import BaseModel, ConfigDict


class EventModel(BaseModel):
    model_config = ConfigDict(extra="ignore", frozen=True)


class PaymentCondition(StrEnum):
    CASH = "CASH"
    CREDIT = "CREDIT"
