"""The content of the files: what a person reads in the PDF and what Excel finds in the cells."""

import io
import json
import threading
from datetime import datetime
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import pytest
from openpyxl import load_workbook
from pypdf import PdfReader

from app.documents.data import InvalidData
from app.documents.texts import TEXTS
from app.rendering.render import Format, Job, Template, TooManyPages, render
from tests.samples import CUSTOMER, INVOICE, ISSUER, REPORT_TABLE, SAMPLES, STATEMENT, changed, long_report

MM = 72 / 25.4


def file(template: str, data: dict, output="PDF", language="es", max_pages=200):
    return render(Job(Template(template), Format(output), language, json.dumps(data).encode()), max_pages)


def pdf(*args, **kwargs) -> PdfReader:
    return PdfReader(io.BytesIO(file(*args, **kwargs).content))


def words(reader: PdfReader) -> str:
    return " ".join(" ".join(page.extract_text() for page in reader.pages).split())


def sheet(template: str, data: dict, language="es"):
    return load_workbook(io.BytesIO(file(template, data, "XLSX", language).content)).active


def cells(worksheet) -> dict:
    """Each text with the cell to its right."""
    return {cell.value: worksheet.cell(cell.row, cell.column + 1) for row in worksheet for cell in row if cell.value}


def test_both_languages_have_the_same_texts():
    assert TEXTS["es"].keys() == TEXTS["en"].keys()


def test_the_invoice_that_the_gateway_sends():
    """The gateway's test compares what it sends with this same file."""
    sample = Path(__file__).parents[4] / "libraries/document-contract/samples/invoice.json"
    text = words(pdf("INVOICE", json.loads(sample.read_text(encoding="utf-8"))))
    assert "<script>alert(1)</script>" in text and "Total RD$ 108,324.00" in text


@pytest.mark.parametrize("language, name, customer, due", [
    ("es", "Factura FAC-000021", "Cliente", "Fecha de vencimiento 29/01/2027"),
    ("en", "Invoice FAC-000021", "Customer", "Due date 29/01/2027"),
])
def test_the_golden_invoice_in_pdf(language, name, customer, due):
    result = file("INVOICE", INVOICE, language=language)
    assert (result.name, result.content_type) == (f"{name}.pdf", "application/pdf")
    text = words(PdfReader(io.BytesIO(result.content)))
    for expected in (name, customer, due, "Factura de Crédito Fiscal Electrónica", "RNC 131-23456-7", "E310000000021",
                     "Subtotal 91,800.00", "ITBIS 16,524.00", "Total RD$ 108,324.00", "aB3dE6"):
        assert expected in text


@pytest.mark.parametrize("language, name, due", [
    ("es", "Factura FAC-000021", "Fecha de vencimiento"), ("en", "Invoice FAC-000021", "Due date"),
])
def test_the_golden_invoice_in_excel_has_numbers_and_dates(language, name, due):
    assert file("INVOICE", INVOICE, "XLSX", language).name == f"{name}.xlsx"
    found = cells(sheet("INVOICE", INVOICE, language))
    assert (found["Total RD$"].value, found["Total RD$"].number_format) == (108324, "#,##0.00")
    assert found["Subtotal"].value == 91800
    assert found["ITBIS"].value == 16524
    assert (found[due].value, found[due].number_format) == (datetime(2027, 1, 29), "dd/mm/yyyy")


def test_the_ticket_is_80_mm_wide_and_as_long_as_what_it_prints():
    short = pdf("INVOICE", INVOICE, "TICKET")
    long = pdf("INVOICE", changed(INVOICE, lines=INVOICE["lines"] * 20), "TICKET")
    assert [len(short.pages), len(long.pages)] == [1, 1]
    assert float(short.pages[0].mediabox.width) == pytest.approx(80 * MM, abs=1)
    assert short.pages[0].mediabox.height < long.pages[0].mediabox.height
    assert "Total RD$ 108,324.00" in words(short)
    assert "aB3dE6" in words(long)  # The last thing on it


@pytest.mark.parametrize("language, label", [("es", "Números de serie"), ("en", "Serial numbers")])
def test_the_serial_numbers_go_below_their_line_in_every_format(language, label):
    laptop, mouse = INVOICE["lines"]
    data = changed(INVOICE, lines=[{**laptop, "serials": ["LT14-0001", "LT14-0002"]}, mouse])
    expected = f"{label}: LT14-0001, LT14-0002"
    for output in ("PDF", "TICKET"):
        text = words(pdf("INVOICE", data, output, language))
        assert expected in text and text.count(label) == 1
    assert f"{laptop['description']}\n{expected}" in cells(sheet("INVOICE", data, language))


def test_an_invoice_with_the_most_serial_numbers_prints_all_of_them():
    serials = [f"LT14-{number:04d}" for number in range(500)]
    data = changed(INVOICE, lines=[{**INVOICE["lines"][0], "quantity": "500", "serials": serials}])
    for output in ("PDF", "TICKET"):
        text = words(pdf("INVOICE", data, output))
        assert all(serial in text for serial in serials)


def test_only_invoices_are_printed_as_a_ticket():
    with pytest.raises(InvalidData):
        file("QUOTE", SAMPLES["QUOTE"], "TICKET")


def test_a_draft_says_so_and_a_simple_invoice_leaves_nothing_empty():
    draft = changed(INVOICE, ncf=None, ncfExpiresOn=None, electronic=None, notes=None, dueDate=None,
                    issuer={"name": "Colmado"}, customer={"name": "Ana"})
    text = words(pdf("INVOICE", draft))
    assert "Borrador" in text and "None" not in text and "NCF" not in text


@pytest.mark.parametrize("template, expected", [
    ("QUOTE", ["Cotización COT-000007", "no es una factura", "Válida hasta 15/01/2027"]),
    ("PURCHASE_ORDER", ["Orden de compra OC-000003", "Proveedor", "Entrega esperada 10/01/2027"]),
    ("STATEMENT", ["Estado de cuenta", "Saldo inicial", "1,500.00", "Saldo final 300.00", "+90 días"]),
    ("REPORT_TABLE", ["Ventas por producto", "Borrador", "01/12/2026 al 31/12/2026", "22.22%", "104,076.00"]),
])
def test_the_other_templates(template, expected):
    text = words(pdf(template, SAMPLES[template]))
    for part in expected:
        assert part in text
    assert sheet(template, SAMPLES[template]).max_row > 5


def test_taxed_and_exempt_amounts_are_apart():
    exempt = {**INVOICE["lines"][0], "itbisExempt": True, "itbisRate": "0", "itbis": "0.00", "discount": "10000.00"}
    text = words(pdf("INVOICE", changed(INVOICE, lines=[exempt, INVOICE["lines"][1]])))
    assert "Gravado 18% 1,800.00 Exento 80,000.00" in text


def test_a_long_document_has_page_numbers_and_repeats_the_header():
    pages = [" ".join(page.extract_text().split()) for page in pdf("REPORT_TABLE", long_report(80)).pages]
    assert len(pages) > 2
    for number, text in enumerate(pages, start=1):
        assert f"Página {number} de {len(pages)}" in text
        assert "Última venta" in text


def test_a_document_with_too_many_pages_is_rejected():
    with pytest.raises(TooManyPages):
        file("REPORT_TABLE", long_report(80), max_pages=2)
    with pytest.raises(TooManyPages):
        file("REPORT_TABLE", long_report(8000))


NAME = "<script>alert(1)</script>"


def test_code_in_the_data_is_text():
    data = changed(INVOICE, customer={**CUSTOMER, "name": NAME}, issuer={**ISSUER, "name": "</style>\"; } <b>X</b>"})
    assert NAME in words(pdf("INVOICE", data))
    assert NAME in words(pdf("INVOICE", data, "TICKET"))
    assert cells(sheet("INVOICE", data))["Cliente"].value == NAME


@pytest.fixture
def visits():
    """A server that writes down who asks it for something."""
    received = []

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            received.append(self.path)
            self.send_response(200)
            self.end_headers()

        def log_message(self, *args):
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{server.server_port}", received
    server.shutdown()


def test_nothing_from_outside_is_loaded(visits, monkeypatch):
    address, received = visits
    with pytest.raises(InvalidData):
        file("INVOICE", changed(INVOICE, issuer={**ISSUER, "logo": f"{address}/logo.png"}))
    for text in (f'<img src="{address}/a.png">', f"url({address}/b.png)",
                 f'"><link rel=stylesheet href="{address}/c.css">'):
        file("INVOICE", changed(INVOICE, notes=text, issuer={**ISSUER, "name": text}))
    # Even if a template did it by mistake.
    from app.rendering import pdf as module
    monkeypatch.setitem(module._CSS, "letter", module.Markup(
        f"body {{ background: url({address}/d.png) }} h1 {{ background: url(file:///etc/passwd) }}"))
    file("INVOICE", INVOICE)
    assert received == []


@pytest.mark.parametrize("name", ["=1+1", "+1", "-1", "@SUM(A1)", "=HYPERLINK(\"http://x\")"])
def test_a_formula_in_the_data_is_text_in_excel(name):
    cell = cells(sheet("INVOICE", changed(INVOICE, customer={"name": name})))["Cliente"]
    assert (cell.value, cell.data_type, cell.quotePrefix) == (name, "s", True)


def test_characters_that_excel_does_not_allow_do_not_break_the_file():
    data = changed(REPORT_TABLE, title="Ventas: [a/b]*?\x01", subtitle="a\x00b")
    worksheet = sheet("REPORT_TABLE", data)
    assert worksheet.title == "Ventas   a b"
    assert "ab" in [cell.value for cell in worksheet["A"]]
    assert file("REPORT_TABLE", data).name == "Ventas- -a-b.pdf"


@pytest.mark.parametrize("change", [
    {"totals": {**INVOICE["totals"], "total": 108324.0}},        # a number and not decimal text
    {"totals": {**INVOICE["totals"], "total": "108324.001"}},
    {"receiptType": "B01"},
    {"lines": []},
    {"customerPhone": "809"},                                    # unknown field
    {"issueDate": "30/12/2026"},
])
def test_unexpected_data_is_rejected_without_repeating_it(change):
    with pytest.raises(InvalidData) as raised:
        file("INVOICE", changed(INVOICE, **change))
    assert "108324" not in str(raised.value) and "809" not in str(raised.value)


@pytest.mark.parametrize("change", [
    {"rows": [["Laptop"]]}, {"rows": [["Laptop", "ayer", "1", "1", "1", "1"]]},
    {"rows": [["Laptop", None, "1", "1", "1", "NaN"]]}, {"rows": [["Laptop", None, "1e9", "1", "1", "1"]]},
])
def test_report_cells_have_to_match_their_column(change):
    with pytest.raises(InvalidData):
        file("REPORT_TABLE", changed(REPORT_TABLE, **change))


def test_a_statement_without_movements():
    assert "Saldo final 1,000.00" in words(pdf("STATEMENT", changed(STATEMENT, movements=[], closingBalance="1000.00")))
