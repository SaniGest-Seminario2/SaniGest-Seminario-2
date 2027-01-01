"""What each template expects in ``data_json``: the contract with the services that ask for documents.

- Names in camelCase. A field that is not here is an error, and so is an amount that is not decimal text.
- Codes and never translated labels (``CREDITO_FISCAL``, ``BOX``): this service puts them in the document's language.
  The exception is ``ReportTable``, whose title and columns only the caller knows.
- The caller calculates: nothing here adds up an amount, except the breakdown by rate of the lines.
"""

from datetime import date
from decimal import Decimal
from typing import Annotated, Literal, Self

from pydantic import (
    AwareDatetime,
    BaseModel,
    BeforeValidator,
    ConfigDict,
    Field,
    StringConstraints,
    ValidationError,
    model_validator,
)
from pydantic.alias_generators import to_camel

from app.documents.values import Kind

_IMAGE = r"^data:image/(png|jpeg);base64,[A-Za-z0-9+/]+={0,2}$"
_MAX_IMAGE_CHARACTERS = 700_000  # 512 KB in Base64


class InvalidData(Exception):
    """The data is not what the template expects. The message has fields and reasons, never values."""


class Model(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, alias_generator=to_camel)


def _decimal_text(value: object) -> object:
    if isinstance(value, str | Decimal):
        return value
    raise ValueError("it has to be decimal text")


Text = Annotated[str, StringConstraints(max_length=4000)]
Money = Annotated[Decimal, BeforeValidator(_decimal_text), Field(max_digits=18, decimal_places=2)]
Quantity = Annotated[Decimal, BeforeValidator(_decimal_text), Field(max_digits=18, decimal_places=4)]
Percent = Annotated[Decimal, BeforeValidator(_decimal_text), Field(max_digits=8, decimal_places=4)]

ReceiptType = Literal["CREDITO_FISCAL", "CONSUMIDOR_FINAL", "REGIMEN_ESPECIAL", "GUBERNAMENTAL"]
PaymentCondition = Literal["CASH", "CREDIT"]
PaymentMethod = Literal["CASH", "TRANSFER", "CARD", "CHECK"]
Unit = Literal["UNIT", "BOX", "PACKAGE", "POUND", "KILOGRAM", "LITER", "METER", "SERVICE", "HOUR", "DAY", "MONTH",
               "PROJECT"]
MovementType = Literal["INVOICE", "CREDIT_NOTE", "DEBIT_NOTE", "PAYMENT"]
AgingRange = Literal["CURRENT", "D1_30", "D31_60", "D61_90", "D90_PLUS"]


class Company(Model):
    """Who issues the document."""

    name: Text
    legal_name: Text | None = None
    tax_id: Text | None = None
    address: Text | None = None
    email: Text | None = None
    phone: Text | None = None
    # Inside the data: an address is not accepted, and nothing is ever downloaded.
    logo: Annotated[str, StringConstraints(pattern=_IMAGE, max_length=_MAX_IMAGE_CHARACTERS)] | None = None


class Party(Model):
    """The customer or the supplier."""

    name: Text
    tax_id: Text | None = None
    address: Text | None = None
    email: Text | None = None
    phone: Text | None = None


class Line(Model):
    """``subtotal`` is before the discount, and ``total`` includes the ITBIS."""

    description: Text
    serials: Annotated[list[Text], Field(max_length=500)] = []  # One for each unit, if the product has them
    quantity: Quantity
    unit: Unit | None = None
    unit_price: Money
    discount_percent: Percent = Decimal(0)
    itbis_rate: Percent
    itbis_exempt: bool = False
    subtotal: Money
    discount: Money = Decimal(0)
    itbis: Money
    total: Money


class Totals(Model):
    """``otherTaxes`` and the rest are already inside ``total``."""

    subtotal: Money
    discount: Money = Decimal(0)
    itbis: Money
    selective_tax: Money = Decimal(0)
    other_taxes: Money = Decimal(0)
    legal_tip: Money = Decimal(0)
    total: Money


class Electronic(Model):
    """What an e-CF has to show. ``simulated``: a test one, without fiscal validity."""

    security_code: Text | None = None
    qr_url: Text | None = None
    signed_at: AwareDatetime | None = None
    simulated: bool = False


class CashGiven(Model):
    """What the customer handed over and their change: only on the receipt printed when selling."""

    received: Money
    change: Money


class SalesDocument(Model):
    issuer: Company
    number: Text
    issue_date: date
    lines: Annotated[list[Line], Field(min_length=1)]
    totals: Totals
    notes: Text | None = None


class Invoice(SalesDocument):
    """``ncf`` is missing only in a draft."""

    customer: Party
    receipt_type: ReceiptType
    ncf: Text | None = None
    ncf_expires_on: date | None = None
    due_date: date | None = None
    payment_condition: PaymentCondition
    payment_method: PaymentMethod | None = None
    payment_reference: Text | None = None
    electronic: Electronic | None = None
    cash: CashGiven | None = None


class Quote(SalesDocument):
    customer: Party
    valid_until: date | None = None


class PurchaseOrder(SalesDocument):
    supplier: Party
    expected_on: date | None = None
    payment_condition: PaymentCondition | None = None


class Movement(Model):
    day: date
    type: MovementType
    number: Text
    due_date: date | None = None
    charge: Money = Decimal(0)
    credit: Money = Decimal(0)
    balance: Money


class AgingAmount(Model):
    range: AgingRange
    amount: Money


class Statement(Model):
    issuer: Company
    customer: Party
    start: date
    end: date
    opening_balance: Money
    movements: list[Movement]
    closing_balance: Money
    aging: list[AgingAmount] = []


class Column(Model):
    label: Text
    kind: Kind = Kind.TEXT


class ReportTable(Model):
    """The cells are text, as in the rest of the contracts: ``"1234.50"``, ``"2026-12-31"``."""

    issuer: Company
    title: Text
    subtitle: Text | None = None
    notice: Text | None = None  # For example, "Borrador"
    start: date | None = None
    end: date | None = None
    columns: Annotated[list[Column], Field(min_length=1, max_length=30)]
    rows: list[list[Text | None]]
    totals: list[Text | None] | None = None  # Last row, in bold

    @model_validator(mode="after")
    def _same_width(self) -> Self:
        width = len(self.columns)
        if any(len(row) != width for row in (*self.rows, *([self.totals] if self.totals else []))):
            raise ValueError("every row needs one cell per column")
        return self


def parse[T: Model](model: type[T], data: bytes) -> T:
    try:
        return model.model_validate_json(data)
    except ValidationError as error:
        problems = (
            f"{'.'.join(map(str, problem['loc']))}: {problem['type']}"
            for problem in error.errors(include_input=False)[:10]
        )
        raise InvalidData("; ".join(problems)) from None
