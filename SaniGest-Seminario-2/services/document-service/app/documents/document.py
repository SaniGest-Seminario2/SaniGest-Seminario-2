"""A document ready to be laid out: what to show and in which order, in its language and without an output format.

Every template is converted into this structure, and each format draws it (``app/rendering``).
"""

from dataclasses import dataclass, field

from app.documents.data import Company
from app.documents.texts import Language
from app.documents.values import Kind, Value


@dataclass(frozen=True)
class Column:
    label: str
    kind: Kind


@dataclass(frozen=True)
class Table:
    columns: list[Column]
    rows: list[list[Value]]
    totals: list[Value] | None = None
    title: str | None = None


@dataclass(frozen=True)
class Field:
    label: str
    value: Value
    strong: bool = False


@dataclass(frozen=True)
class Item:
    """A line in the narrow format of the ticket."""

    name: str
    detail: str
    amount: Value
    serials: str | None = None


@dataclass(frozen=True)
class Seal:
    """An e-CF's QR and what goes with it."""

    qr_url: str
    details: list[Field]


@dataclass(frozen=True)
class Document:
    language: Language
    issuer: Company
    title: str
    file_name: str  # Without extension
    subtitle: str | None = None
    notices: list[str] = field(default_factory=list)
    party: list[Field] = field(default_factory=list)
    facts: list[Field] = field(default_factory=list)
    tables: list[Table] = field(default_factory=list)
    items: list[Item] = field(default_factory=list)
    summary: list[Field] = field(default_factory=list)
    notes: Field | None = None
    seal: Seal | None = None
