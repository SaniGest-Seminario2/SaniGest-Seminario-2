"""From a request to a file. It runs in its own process (``worker``)."""

import re
from dataclasses import dataclass
from enum import StrEnum

from app.documents import builders, data
from app.documents.data import InvalidData
from app.documents.texts import Language
from app.rendering import pdf, xlsx
from app.rendering.pdf import TooManyPages

__all__ = ["File", "Format", "InvalidData", "Job", "Template", "TooManyPages", "render"]


class Template(StrEnum):
    INVOICE = "INVOICE"
    QUOTE = "QUOTE"
    PURCHASE_ORDER = "PURCHASE_ORDER"
    STATEMENT = "STATEMENT"
    REPORT_TABLE = "REPORT_TABLE"


class Format(StrEnum):
    PDF = "PDF"
    TICKET = "TICKET"
    XLSX = "XLSX"


@dataclass(frozen=True)
class Job:
    template: Template
    format: Format
    language: Language
    data: bytes


@dataclass(frozen=True)
class File:
    name: str
    content_type: str
    content: bytes


_PDF = "application/pdf"
_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

_TEMPLATES = {
    Template.INVOICE: (data.Invoice, builders.build_invoice),
    Template.QUOTE: (data.Quote, builders.build_quote),
    Template.PURCHASE_ORDER: (data.PurchaseOrder, builders.build_purchase_order),
    Template.STATEMENT: (data.Statement, builders.build_statement),
    Template.REPORT_TABLE: (data.ReportTable, builders.build_report_table),
}


def render(job: Job, max_pages: int) -> File:
    if job.format is Format.TICKET and job.template is not Template.INVOICE:
        raise InvalidData("only invoices are printed as a ticket")
    model, build = _TEMPLATES[job.template]
    document = build(data.parse(model, job.data), job.language)
    name = re.sub(r"[^\w .,()-]+", "-", document.file_name).strip(" .-")[:100] or "SaniGest"
    if job.format is Format.XLSX:
        return File(f"{name}.xlsx", _XLSX, xlsx.render_workbook(document))
    draw = pdf.render_ticket if job.format is Format.TICKET else pdf.render_letter
    return File(f"{name}.pdf", _PDF, draw(document, max_pages))
