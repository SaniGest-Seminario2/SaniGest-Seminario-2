"""Excel: amounts are numbers and dates are dates, so that they can be added up and sorted.

The text of the data is always text: ``=1+1`` in a customer's name is not a formula (formula injection).
"""

import io
import re
from decimal import Decimal

from openpyxl import Workbook
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.utils import get_column_letter
from openpyxl.worksheet.worksheet import Worksheet

from app.documents.document import Document, Field, Table
from app.documents.values import Kind, Value, tax_id, text_value

_FORMATS = {Kind.MONEY: "#,##0.00", Kind.QUANTITY: "#,##0.####", Kind.PERCENT: "0.##%", Kind.INTEGER: "#,##0",
            Kind.DATE: "dd/mm/yyyy"}
_FORMULA = ("=", "+", "-", "@", "\t", "\r")
# XML does not allow them, and openpyxl fails if it finds them.
_CONTROL = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f]")
_HEADER = PatternFill("solid", fgColor="153C5D")
_MAX_WIDTH = 60


def render_workbook(document: Document) -> bytes:
    book = Workbook()
    sheet = book.active
    sheet.title = _sheet_name(document.title)
    row = _heading(sheet, document)
    for number, table in enumerate(document.tables):
        row = _table(sheet, table, row + 1, repeat=number == 0)
    column = max((len(table.columns) for table in document.tables), default=2)
    for field in document.summary:
        row = _pair(sheet, field, row + (field is document.summary[0]), max(column - 1, 1))
    if document.notes:
        row = _pair(sheet, document.notes, row + 1)
    if document.seal:
        for field in (*document.seal.details, Field("QR", text_value(document.seal.qr_url))):
            row = _pair(sheet, field, row)
    output = io.BytesIO()
    book.save(output)
    return output.getvalue()


def _heading(sheet: Worksheet, document: Document) -> int:
    """Company, title and data, one per row. Returns the next free row."""
    issuer = document.issuer
    lines = [
        (issuer.name, 14),
        (issuer.legal_name if issuer.legal_name != issuer.name else None, 0),
        (tax_id(issuer.tax_id) if issuer.tax_id else None, 0),
        (issuer.address, 0),
        (document.title, 13),
        (document.subtitle, 0),
        *((notice, 0) for notice in document.notices),
    ]
    row = 1
    for line, size in lines:
        if line:
            cell = _write(sheet, row, 1, text_value(line))
            if size:
                cell.font = Font(bold=True, size=size)
            row += 1
    row += 1
    for field in (*document.party, *document.facts):
        row = _pair(sheet, field, row)
    return row


def _pair(sheet: Worksheet, field: Field, row: int, column: int = 1) -> int:
    for offset, value in enumerate((text_value(field.label), field.value)):
        cell = _write(sheet, row, column + offset, value)
        if field.strong:
            cell.font = Font(bold=True)
    return row + 1


def _table(sheet: Worksheet, table: Table, row: int, repeat: bool) -> int:
    if table.title:
        _write(sheet, row, 1, text_value(table.title)).font = Font(bold=True)
        row += 1
    for column, header in enumerate(table.columns, start=1):
        cell = _write(sheet, row, column, text_value(header.label))
        cell.font = Font(bold=True, color="FFFFFF")
        cell.fill = _HEADER
        cell.alignment = Alignment(horizontal="right" if header.kind.numeric else "left", wrap_text=True)
        longest = max((len(str(cells[column - 1])) for cells in table.rows), default=0)
        letter = get_column_letter(column)
        width = min(max(longest, len(header.label)) + 3, _MAX_WIDTH)
        sheet.column_dimensions[letter].width = max(width, sheet.column_dimensions[letter].width if not repeat else 0)
    if repeat:
        sheet.print_title_rows = f"{row}:{row}"
    for values in table.rows:
        row += 1
        for column, value in enumerate(values, start=1):
            _write(sheet, row, column, value)
    if table.totals:
        row += 1
        for column, value in enumerate(table.totals, start=1):
            _write(sheet, row, column, value).font = Font(bold=True)
    return row + 1


def _write(sheet: Worksheet, row: int, column: int, value: Value):
    cell = sheet.cell(row, column)
    if value.raw is None or value.raw == "":
        return cell
    if value.kind is Kind.TEXT:
        content = _CONTROL.sub("", value.raw)
        cell.value = content
        cell.data_type = "s"
        if "\n" in content:
            cell.alignment = Alignment(vertical="top", wrap_text=True)
        # The mark that Excel sets when typing an apostrophe: editing the cell does not turn it into a formula either.
        cell.quotePrefix = content.startswith(_FORMULA)
    else:
        cell.value = value.raw / Decimal(100) if value.kind is Kind.PERCENT else value.raw
        cell.number_format = _FORMATS[value.kind]
    return cell


def _sheet_name(title: str) -> str:
    """Excel does not allow these characters nor more than 31."""
    return re.sub(r"[\[\]:*?/\\\x00-\x1f]", " ", title).strip(" '")[:31] or "Hoja1"
