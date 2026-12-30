"""From each template's data to its document."""

import re
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from zoneinfo import ZoneInfo

from app.documents import data as d
from app.documents.document import Column, Document, Field, Item, Seal, Table
from app.documents.texts import ELECTRONIC, RECEIPT_TITLES, TEXTS, Language
from app.documents.values import Kind, Value, day, money, percent, quantity, tax_id, text

_ZONE = ZoneInfo("America/Santo_Domingo")


def invoice(i: d.Invoice, language: Language) -> Document:
    t = TEXTS[language]
    title = RECEIPT_TITLES[i.receipt_type] + (f" {ELECTRONIC}" if i.electronic else "")
    notices = [t["draft"]] if i.ncf is None else []
    if i.electronic and i.electronic.simulated:
        notices.append(t["test_invoice"])
    facts = [
        *([Field("e-NCF" if i.electronic else "NCF", text(i.ncf), strong=True)] if i.ncf else []),
        *_dates(t, sequence_expiry=i.ncf_expires_on, issue_date=i.issue_date, due_date=i.due_date),
        Field(t["payment_condition"], text(t[f"condition_{i.payment_condition}"])),
    ]
    if i.payment_method:
        facts.append(Field(t["payment_method"], text(t[f"method_{i.payment_method}"])))
    if i.payment_reference:
        facts.append(Field(t["payment_reference"], text(i.payment_reference)))
    cash = [Field(t["received"], money(i.cash.received)), Field(t["change"], money(i.cash.change))] if i.cash else []
    return _sales(i, language, title=title, name=t["invoice"], notices=notices, facts=facts,
                  party=_party(t["customer"], i.customer), after_total=cash,
                  seal=_seal(t, i.electronic) if i.electronic else None)


def quote(q: d.Quote, language: Language) -> Document:
    t = TEXTS[language]
    return _sales(q, language, title=t["quote"], name=t["quote"], notices=[t["not_fiscal"]],
                  facts=_dates(t, issue_date=q.issue_date, valid_until=q.valid_until),
                  party=_party(t["customer"], q.customer))


def purchase_order(o: d.PurchaseOrder, language: Language) -> Document:
    t = TEXTS[language]
    facts = _dates(t, issue_date=o.issue_date, expected_on=o.expected_on)
    if o.payment_condition:
        facts.append(Field(t["payment_condition"], text(t[f"condition_{o.payment_condition}"])))
    return _sales(o, language, title=t["purchase_order"], name=t["purchase_order"], facts=facts,
                  party=_party(t["supplier"], o.supplier))


def statement(s: d.Statement, language: Language) -> Document:
    t = TEXTS[language]
    movements = Table(
        [Column(t["date"], Kind.DATE), Column(t["movement"], Kind.TEXT), Column(t["number"], Kind.TEXT),
         Column(t["due_date"], Kind.DATE), Column(t["charge"], Kind.MONEY), Column(t["credit"], Kind.MONEY),
         Column(t["balance"], Kind.MONEY)],
        [[day(s.start), text(t["opening_balance"]), text(None), day(None), money(None), money(None),
          money(s.opening_balance)],
         *([day(m.day), text(t[f"movement_{m.type}"]), text(m.number), day(m.due_date), money(m.charge or None),
            money(m.credit or None), money(m.balance)] for m in s.movements)],
    )
    aging = Table([Column(t[f"aging_{a.range}"], Kind.MONEY) for a in s.aging], [[money(a.amount) for a in s.aging]],
                  title=t["aging"])
    return Document(
        language=language, issuer=s.issuer, title=t["statement"], file_name=f"{t['statement']} {s.customer.name}",
        party=_party(t["customer"], s.customer), facts=[_period(t, s.start, s.end)],
        tables=[movements, *([aging] if s.aging else [])],
        summary=[Field(t["closing_balance"], money(s.closing_balance), strong=True)],
    )


def report_table(r: d.ReportTable, language: Language) -> Document:
    t = TEXTS[language]
    kinds = [c.kind for c in r.columns]
    table = Table([Column(c.label, c.kind) for c in r.columns], [_cells(row, kinds) for row in r.rows],
                  _cells(r.totals, kinds, totals=True) if r.totals else None)
    return Document(
        language=language, issuer=r.issuer, title=r.title, subtitle=r.subtitle, file_name=r.title,
        notices=[r.notice] if r.notice else [], facts=[_period(t, r.start, r.end)] if r.start and r.end else [],
        tables=[table],
    )


def _sales(s: d.SalesDocument, language: Language, *, title: str, name: str, facts: list[Field], party: list[Field],
           notices: list[str] | None = None, after_total: list[Field] | None = None,
           seal: Seal | None = None) -> Document:
    t = TEXTS[language]
    table = Table(
        [Column(t["item"], Kind.TEXT), Column(t["quantity"], Kind.QUANTITY), Column(t["unit"], Kind.TEXT),
         Column(t["unit_price"], Kind.MONEY), Column(t["discount"], Kind.MONEY), Column(t["itbis_rate"], Kind.PERCENT),
         Column("ITBIS", Kind.MONEY), Column(t["total"], Kind.MONEY)],
        [[text(x.description), quantity(x.quantity), text(t[f"unit_{x.unit}"] if x.unit else None), money(x.unit_price),
          money(x.discount), _rate(t, x), money(x.itbis), money(x.total)] for x in s.lines],
    )
    items = [Item(x.description, f"{quantity(x.quantity)} × {money(x.unit_price)} · ITBIS {_rate(t, x)}",
                  money(x.subtotal)) for x in s.lines]
    totals = s.totals
    summary = [
        Field(t["subtotal"], money(totals.subtotal)),
        *([Field(t["discount"], money(totals.discount))] if totals.discount else []),
        *_breakdown(t, s.lines),
        Field("ITBIS", money(totals.itbis)),
        *(Field(t[tax], money(getattr(totals, tax))) for tax in ("selective_tax", "other_taxes", "legal_tip")
          if getattr(totals, tax)),
        Field(f"{t['total']} RD$", money(totals.total), strong=True),
        *(after_total or []),
    ]
    return Document(
        language=language, issuer=s.issuer, title=title, subtitle=f"{name} {s.number}", file_name=f"{name} {s.number}",
        notices=notices or [], party=party, facts=facts, tables=[table], items=items, summary=summary,
        notes=Field(t["notes"], text(s.notes)) if s.notes else None, seal=seal,
    )


def _rate(t: dict[str, str], line: d.Line) -> Value:
    return text(t["exempt"]) if line.itbis_exempt else percent(line.itbis_rate)


def _breakdown(t: dict[str, str], lines: list[d.Line]) -> list[Field]:
    """Amount without ITBIS of each rate, from the highest to the lowest, and the exempt part at the end."""
    groups: dict[Decimal | None, Decimal] = {}
    for line in lines:
        rate = None if line.itbis_exempt else line.itbis_rate.normalize()
        groups[rate] = groups.get(rate, Decimal(0)) + line.subtotal - line.discount
    order = sorted(groups, key=lambda rate: -1 if rate is None else rate, reverse=True)
    return [Field(t["exempt"] if rate is None else t["taxed"].format(rate=percent(rate)), money(groups[rate]))
            for rate in order]


def _dates(t: dict[str, str], **dates: date | None) -> list[Field]:
    return [Field(t[name], day(value)) for name, value in dates.items() if value]


def _period(t: dict[str, str], start: date, end: date) -> Field:
    return Field(t["period"], text(t["period_value"].format(start=day(start), end=day(end))))


def _party(label: str, p: d.Party) -> list[Field]:
    contact = [tax_id(p.tax_id) if p.tax_id else None, p.address, p.phone, p.email]
    return [Field(label, text(p.name), strong=True), *(Field("", text(line)) for line in contact if line)]


def _seal(t: dict[str, str], e: d.Electronic) -> Seal | None:
    if not e.qr_url:
        return None
    details = [Field(t["security_code"], text(e.security_code))] if e.security_code else []
    if e.signed_at:
        details.append(Field(t["signed_at"], text(_date_time(t, e.signed_at))))
    return Seal(e.qr_url, details)


def _date_time(t: dict[str, str], instant: datetime) -> str:
    local = instant.astimezone(_ZONE)
    return f"{local:%d/%m/%Y} {local.hour % 12 or 12}:{local:%M} {t['am' if local.hour < 12 else 'pm']}"


_NUMBER = re.compile(r"-?\d{1,18}(\.\d{1,6})?")


def _cells(row: list[str | None], kinds: list[Kind], totals: bool = False) -> list[Value]:
    """In the totals row, a cell that is not of its column's type is a label ("Total")."""
    cells = []
    for raw, kind in zip(row, kinds, strict=True):
        try:
            cells.append(_cell(raw, kind))
        except (ValueError, InvalidOperation):
            if not totals:
                raise d.InvalidData(f"rows: a cell is not {kind}") from None
            cells.append(text(raw))
    return cells


def _cell(raw: str | None, kind: Kind) -> Value:
    if raw is None or raw == "":
        return Value(kind, None)
    if kind is Kind.TEXT:
        return text(raw)
    if kind is Kind.DATE:
        return day(date.fromisoformat(raw))
    if not _NUMBER.fullmatch(raw):
        raise ValueError
    return Value(kind, Decimal(raw))
