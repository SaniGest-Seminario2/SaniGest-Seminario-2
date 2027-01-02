"""Arguments several tools share."""

from datetime import date
from typing import Annotated

from pydantic import Field, model_validator

from app.assistant.tools.base import Args

Day = Annotated[date, Field(description="AAAA-MM-DD")]
Uuid = Annotated[str, Field(pattern=r"^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$")]
Text = Annotated[str, Field(min_length=1, max_length=100)]


class Period(Args):
    desde: Day
    hasta: Day

    @model_validator(mode="after")
    def _ordered(self):
        if self.desde > self.hasta:
            raise ValueError("desde debe ser anterior o igual a hasta")
        return self


class ComparablePeriod(Period):
    comparar_desde: Day | None = Field(default=None, description="Inicio del período con el que se compara")
    comparar_hasta: Day | None = Field(default=None, description="Fin del período con el que se compara")

    @model_validator(mode="after")
    def _comparison(self):
        if (self.comparar_desde is None) != (self.comparar_hasta is None):
            raise ValueError("comparar_desde y comparar_hasta van juntas")
        if self.comparar_desde and self.comparar_desde > self.comparar_hasta:
            raise ValueError("comparar_desde debe ser anterior o igual a comparar_hasta")
        return self


class NoArgs(Args):
    pass
