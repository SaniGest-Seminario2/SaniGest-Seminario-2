"""PDF on letter paper and on an 80 mm roll, with WeasyPrint.

The data is text and never code: Jinja escapes everything it writes. Even so, the templates cannot load anything from
outside: only images that are already inside the document (``data:``) are opened.
"""

from importlib import resources

import segno
from jinja2 import Environment, PackageLoader, StrictUndefined
from markupsafe import Markup
from weasyprint import HTML
from weasyprint.text.fonts import FontConfiguration
from weasyprint.urls import URLFetcher

from app.documents.document import Document
from app.documents.texts import TEXTS
from app.documents.values import tax_id

_PX_PER_MM = 96 / 25.4
_ROLL_MM = 5000  # The longest page that a PDF allows is 5,080 mm
_LANDSCAPE_FROM = 9  # Columns
_LONG_WORD = 20  # Characters: it could be wider than its column
_ROWS_PER_PAGE = 35  # More never fit
_LOCALES = {"es": "es-DO", "en": "en-US"}


class TooManyPages(Exception):
    def __init__(self, maximum: int):
        super().__init__(maximum)
        self.maximum = maximum


def _css_string(text: str) -> Markup:
    """For a string inside ``<style>``: every character that is not a letter, a digit or a space, by its code."""
    return Markup(
        "".join(
            character if character.isalnum() or character == " " else f"\\{ord(character):06x}" for character in text
        )
    )


_templates = Environment(loader=PackageLoader("app.rendering", ""), autoescape=True, undefined=StrictUndefined,
                         trim_blocks=True, lstrip_blocks=True)
_templates.filters["css"] = _css_string
_templates.tests["long"] = lambda value: any(len(word) > _LONG_WORD for word in str(value).split())
_CSS = {name: Markup(resources.files("app.rendering").joinpath(f"{name}.css").read_text(encoding="utf-8"))
        for name in ("letter", "ticket")}


def _layout(template: str, document: Document, **extra):
    issuer = document.issuer
    issuer_lines = [
        issuer.legal_name if issuer.legal_name != issuer.name else None,
        tax_id(issuer.tax_id) if issuer.tax_id else None,
        issuer.address,
        issuer.phone,
        issuer.email,
    ]
    qr = segno.make(document.seal.qr_url, error="m", micro=False).svg_data_uri(border=2) if document.seal else None
    html = _templates.get_template(f"{template}.html").render(
        document=document, texts=TEXTS[document.language], lang=_LOCALES[document.language], css=_CSS[template], qr=qr,
        issuer_lines=[line for line in issuer_lines if line], **extra)
    fetcher = URLFetcher(allowed_protocols=("data",), allow_redirects=False)
    return HTML(string=html, url_fetcher=fetcher).render(font_config=FontConfiguration())


def render_letter(document: Document, max_pages: int) -> bytes:
    if sum(len(table.rows) for table in document.tables) > max_pages * _ROWS_PER_PAGE:
        raise TooManyPages(max_pages)  # Without spending the time to lay it out
    pages = _layout("letter", document, wide=any(len(table.columns) >= _LANDSCAPE_FROM for table in document.tables))
    return _write(pages, max_pages)


def render_ticket(document: Document, max_pages: int) -> bytes:
    """The paper is as long as what it prints: it is laid out once to measure it and again on its size."""
    pages = _layout("ticket", document, height=_ROLL_MM)
    if len(pages.pages) == 1:
        body = pages.pages[0]._page_box.children[0].children[0]
        pages = _layout("ticket", document, height=round(body.margin_height() / _PX_PER_MM + 1, 1))
    return _write(pages, max_pages)


def _write(document, max_pages: int) -> bytes:
    if len(document.pages) > max_pages:
        raise TooManyPages(max_pages)
    return document.write_pdf()
