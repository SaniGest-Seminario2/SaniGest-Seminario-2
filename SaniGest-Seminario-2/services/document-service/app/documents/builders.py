"""From each template's data to its document."""

import re
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from zoneinfo import ZoneInfo

from app.documents import data
from app.documents.document import Column, Document, Field, Item, Seal, Table
from app.documents.texts import ELECTRONIC, RECEIPT_TITLES, TEXTS, Language
from app.documents.values import Kind, Value, day_value, money_value, percent_value, quantity_value, tax_id, text_value

_ZONE = ZoneInfo("America/Santo_Domingo")


def build_invoice(invoice_data: data.Invoice, language: Language) -> Document:
    texts = TEXTS[language]
    title = RECEIPT_TITLES[invoice_data.receipt_type] + (f" {ELECTRONIC}" if invoice_data.electronic else "")
    notices = [texts["draft"]] if invoice_data.ncf is None else []
    if invoice_data.electronic and invoice_data.electronic.simulated:
        notices.append(texts["test_invoice"])
    facts = [
        *(
            [Field("e-NCF" if invoice_data.electronic else "NCF", text_value(invoice_data.ncf), strong=True)]
            if invoice_data.ncf
            else []
        ),
        *_dates(
            texts,
            sequence_expiry=invoice_data.ncf_expires_on,
            issue_date=invoice_data.issue_date,
            due_date=invoice_data.due_date,
        ),
        Field(texts["payment_condition"], text_value(texts[f"condition_{invoice_data.payment_condition}"])),
    ]
    if invoice_data.payment_method:
        facts.append(Field(texts["payment_method"], text_value(texts[f"method_{invoice_data.payment_method}"])))
    if invoice_data.payment_reference:
        facts.append(Field(texts["payment_reference"], text_value(invoice_data.payment_reference)))
    cash = (
        [
            Field(texts["received"], money_value(invoice_data.cash.received)),
            Field(texts["change"], money_value(invoice_data.cash.change)),
        ]
        if invoice_data.cash
        else []
    )
    return _sales(invoice_data, language, title=title, name=texts["invoice"], notices=notices, facts=facts,
                  party=_party(texts["customer"], invoice_data.customer), after_total=cash,
                  seal=_seal(texts, invoice_data.electronic) if invoice_data.electronic else None)


def build_quote(quote_data: data.Quote, language: Language) -> Document:
    texts = TEXTS[language]
    return _sales(quote_data, language, title=texts["quote"], name=texts["quote"], notices=[texts["not_fiscal"]],
                  facts=_dates(texts, issue_date=quote_data.issue_date, valid_until=quote_data.valid_until),
                  party=_party(texts["customer"], quote_data.customer))


def build_purchase_order(order_data: data.PurchaseOrder, language: Language) -> Document:
    texts = TEXTS[language]
    facts = _dates(texts, issue_date=order_data.issue_date, expected_on=order_data.expected_on)
    if order_data.payment_condition:
        facts.append(Field(texts["payment_condition"], text_value(texts[f"condition_{order_data.payment_condition}"])))
    return _sales(order_data, language, title=texts["purchase_order"], name=texts["purchase_order"], facts=facts,
                  party=_party(texts["supplier"], order_data.supplier))


def build_statement(statement_data: data.Statement, language: Language) -> Document:
    texts = TEXTS[language]
    movements = Table(
        [
            Column(texts["date"], Kind.DATE),
            Column(texts["movement"], Kind.TEXT),
            Column(texts["number"], Kind.TEXT),
            Column(texts["due_date"], Kind.DATE),
            Column(texts["charge"], Kind.MONEY),
            Column(texts["credit"], Kind.MONEY),
            Column(texts["balance"], Kind.MONEY),
        ],
        [
            [
                day_value(statement_data.start),
                text_value(texts["opening_balance"]),
                text_value(None),
                day_value(None),
                money_value(None),
                money_value(None),
                money_value(statement_data.opening_balance),
            ],
            *(
                [
                    day_value(movement.day),
                    text_value(texts[f"movement_{movement.type}"]),
                    text_value(movement.number),
                    day_value(movement.due_date),
                    money_value(movement.charge or None),
                    money_value(movement.credit or None),
                    money_value(movement.balance),
                ]
                for movement in statement_data.movements
            ),
        ],
    )
    aging = Table(
        [Column(texts[f"aging_{bucket.range}"], Kind.MONEY) for bucket in statement_data.aging],
        [[money_value(bucket.amount) for bucket in statement_data.aging]],
        title=texts["aging"],
    )
    return Document(
        language=language,
        issuer=statement_data.issuer,
        title=texts["statement"],
        file_name=f"{texts['statement']} {statement_data.customer.name}",
        party=_party(texts["customer"], statement_data.customer),
        facts=[_period(texts, statement_data.start, statement_data.end)],
        tables=[movements, *([aging] if statement_data.aging else [])],
        summary=[Field(texts["closing_balance"], money_value(statement_data.closing_balance), strong=True)],
    )


def build_report_table(report_data: data.ReportTable, language: Language) -> Document:
    texts = TEXTS[language]
    kinds = [column.kind for column in report_data.columns]
    table = Table(
        [Column(column.label, column.kind) for column in report_data.columns],
        [_cells(row, kinds) for row in report_data.rows],
        _cells(report_data.totals, kinds, totals=True) if report_data.totals else None,
    )
    return Document(
        language=language,
        issuer=report_data.issuer,
        title=report_data.title,
        subtitle=report_data.subtitle,
        file_name=report_data.title,
        notices=[report_data.notice] if report_data.notice else [],
        facts=[_period(texts, report_data.start, report_data.end)] if report_data.start and report_data.end else [],
        tables=[table],
    )


def _sales(
    sales_data: data.SalesDocument,
    language: Language,
    *,
    title: str,
    name: str,
    facts: list[Field],
    party: list[Field],
    notices: list[str] | None = None,
    after_total: list[Field] | None = None,
    seal: Seal | None = None,
) -> Document:
    texts = TEXTS[language]
    table = Table(
        [
            Column(texts["item"], Kind.TEXT),
            Column(texts["quantity"], Kind.QUANTITY),
            Column(texts["unit"], Kind.TEXT),
            Column(texts["unit_price"], Kind.MONEY),
            Column(texts["discount"], Kind.MONEY),
            Column(texts["itbis_rate"], Kind.PERCENT),
            Column("ITBIS", Kind.MONEY),
            Column(texts["total"], Kind.MONEY),
        ],
        [
            [
                text_value("\n".join(filter(None, (line.description, _serials(texts, line))))),
                quantity_value(line.quantity),
                text_value(texts[f"unit_{line.unit}"] if line.unit else None),
                money_value(line.unit_price),
                money_value(line.discount),
                _rate(texts, line),
                money_value(line.itbis),
                money_value(line.total),
            ]
            for line in sales_data.lines
        ],
    )
    items = [
        Item(
            line.description,
            f"{quantity_value(line.quantity)} × {money_value(line.unit_price)} · ITBIS {_rate(texts, line)}",
            money_value(line.subtotal),
            _serials(texts, line),
        )
        for line in sales_data.lines
    ]
    totals = sales_data.totals
    summary = [
        Field(texts["subtotal"], money_value(totals.subtotal)),
        *([Field(texts["discount"], money_value(totals.discount))] if totals.discount else []),
        *_breakdown(texts, sales_data.lines),
        Field("ITBIS", money_value(totals.itbis)),
        *(Field(texts[tax], money_value(getattr(totals, tax))) for tax in ("selective_tax", "other_taxes", "legal_tip")
          if getattr(totals, tax)),
        Field(f"{texts['total']} RD$", money_value(totals.total), strong=True),
        *(after_total or []),
    ]
    return Document(
        language=language,
        issuer=sales_data.issuer,
        title=title,
        subtitle=f"{name} {sales_data.number}",
        file_name=f"{name} {sales_data.number}",
        notices=notices or [],
        party=party,
        facts=facts,
        tables=[table],
        items=items,
        summary=summary,
        notes=Field(texts["notes"], text_value(sales_data.notes)) if sales_data.notes else None,
        seal=seal,
    )


def _rate(texts: dict[str, str], line: data.Line) -> Value:
    return text_value(texts["exempt"]) if line.itbis_exempt else percent_value(line.itbis_rate)


def _serials(texts: dict[str, str], line: data.Line) -> str | None:
    return f"{texts['serials']}: {', '.join(line.serials)}" if line.serials else None


def _breakdown(texts: dict[str, str], lines: list[data.Line]) -> list[Field]:
    """Amount without ITBIS of each rate, from the highest to the lowest, and the exempt part at the end."""
    groups: dict[Decimal | None, Decimal] = {}
    for line in lines:
        rate = None if line.itbis_exempt else line.itbis_rate.normalize()
        groups[rate] = groups.get(rate, Decimal(0)) + line.subtotal - line.discount
    order = sorted(groups, key=lambda rate: -1 if rate is None else rate, reverse=True)
    return [
        Field(
            texts["exempt"] if rate is None else texts["taxed"].format(rate=percent_value(rate)),
            money_value(groups[rate]),
        )
        for rate in order
    ]


def _dates(texts: dict[str, str], **dates: date | None) -> list[Field]:
    return [Field(texts[name], day_value(value)) for name, value in dates.items() if value]


def _period(texts: dict[str, str], start: date, end: date) -> Field:
    return Field(texts["period"], text_value(texts["period_value"].format(start=day_value(start), end=day_value(end))))


def _party(label: str, party: data.Party) -> list[Field]:
    contact = [tax_id(party.tax_id) if party.tax_id else None, party.address, party.phone, party.email]
    return [
        Field(label, text_value(party.name), strong=True),
        *(Field("", text_value(line)) for line in contact if line),
    ]


def _seal(texts: dict[str, str], electronic: data.Electronic) -> Seal | None:
    if not electronic.qr_url:
        return None
    details = [Field(texts["security_code"], text_value(electronic.security_code))] if electronic.security_code else []
    if electronic.signed_at:
        details.append(Field(texts["signed_at"], text_value(_date_time(texts, electronic.signed_at))))
    return Seal(electronic.qr_url, details)


def _date_time(texts: dict[str, str], instant: datetime) -> str:
    local = instant.astimezone(_ZONE)
    return f"{local:%d/%m/%Y} {local.hour % 12 or 12}:{local:%M} {texts['am' if local.hour < 12 else 'pm']}"


_NUMBER = re.compile(r"-?\d{1,18}(\.\d{1,6})?")


def _cells(row: list[str | None], kinds: list[Kind], totals: bool = False) -> list[Value]:
    """In the totals row, a cell that is not of its column's type is a label ("Total")."""
    cells = []
    for raw, kind in zip(row, kinds, strict=True):
        try:
            cells.append(_cell(raw, kind))
        except (ValueError, InvalidOperation):
            if not totals:
                raise data.InvalidData(f"rows: a cell is not {kind}") from None
            cells.append(text_value(raw))
    return cells


def _cell(raw: str | None, kind: Kind) -> Value:
    if raw is None or raw == "":
        return Value(kind, None)
    if kind is Kind.TEXT:
        return text_value(raw)
    if kind is Kind.DATE:
        return day_value(date.fromisoformat(raw))
    if not _NUMBER.fullmatch(raw):
        raise ValueError
    return Value(kind, Decimal(raw))
