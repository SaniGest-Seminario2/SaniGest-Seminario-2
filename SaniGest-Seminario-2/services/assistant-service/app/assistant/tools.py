"""Tools the model can request. They are all queries; none modifies data.

Rules:
- Each tool declares the permissions it requires. The model only gets the ones the user can use, and the service that
  owns the data checks again on every call.
- The company and the identity come from ``Caller``; they are not arguments of the model.
- Results are built field by field: the service's whole response is never copied. National IDs, RNCs, emails, phone
  numbers, addresses, notes, bank references and movement concepts (free text) do not go out to the AI provider.
- Totals, differences and percentages are calculated here or in the service, not in the model.
- Without ``SALES_READ`` nobody can reconstruct the sales: ``buscar_facturas`` only accepts an invoice or a customer,
  without dates or totals, and ``cuentas_por_cobrar`` offers neither the paid ones nor what was collected in a period.
"""

import asyncio
from collections import defaultdict
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import date
from decimal import ROUND_HALF_UP, Decimal
from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from app.assistant import help_guide
from app.assistant.english import help_article
from app.clients.backends import BackendDenied, BackendNotFound, Backends, BackendUnavailable, Caller
from app.grpc.generated import (
    analytics_pb2,
    customer_pb2,
    invoice_pb2,
    movement_pb2,
    product_pb2,
    receivable_pb2,
    sale_pb2,
)
from app.security.access import Access

ROWS = 10
MAX_ROWS = 100  # maximum the services accept


@dataclass(frozen=True)
class Link:
    label: str
    path: str


@dataclass
class Result:
    data: dict[str, Any]
    links: list[Link] = field(default_factory=list)
    empty: bool = False


@dataclass(frozen=True)
class Context:
    backends: Backends
    caller: Caller
    access: Access
    today: date
    english: bool = False

    async def call(self, name: str, request):
        return await self.backends.call(name, request, self.caller)


class Args(BaseModel):
    model_config = ConfigDict(extra="forbid")


@dataclass(frozen=True)
class Tool:
    name: str
    topic: str
    permissions: frozenset[str]
    description: str
    args: type[Args]
    run: Callable[[Context, Any], Awaitable[Result]]


# ---------------------------------------------------------------------------------------------------------- arguments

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


# --------------------------------------------------------------------------------------------------------- utilities

_CONDITION = {invoice_pb2.INVOICE_PAYMENT_CONDITION_CASH: "contado",
              invoice_pb2.INVOICE_PAYMENT_CONDITION_CREDIT: "crédito"}
_PAYMENT = {invoice_pb2.INVOICE_PAYMENT_STATUS_PAID: "pagada", invoice_pb2.INVOICE_PAYMENT_STATUS_PENDING: "pendiente",
            invoice_pb2.INVOICE_PAYMENT_STATUS_PARTIAL: "pago parcial"}
_STOCK = {product_pb2.STOCK_STATUS_AVAILABLE: "disponible", product_pb2.STOCK_STATUS_AT_MINIMUM: "en el mínimo",
          product_pb2.STOCK_STATUS_LOW: "bajo", product_pb2.STOCK_STATUS_OUT_OF_STOCK: "agotado"}
_METHOD = {invoice_pb2.PAYMENT_METHOD_CASH: "efectivo", invoice_pb2.PAYMENT_METHOD_TRANSFER: "transferencia",
           invoice_pb2.PAYMENT_METHOD_CARD: "tarjeta", invoice_pb2.PAYMENT_METHOD_CHECK: "cheque"}
_MOVEMENT = {movement_pb2.MOVEMENT_TYPE_INCOME: "ingreso", movement_pb2.MOVEMENT_TYPE_EXPENSE: "egreso",
             movement_pb2.MOVEMENT_TYPE_INTERNAL_TRANSFER: "transferencia interna"}


def _clean(**values) -> dict[str, Any]:
    """Removes what is empty: a field the service omitted because of permissions must not look like a zero."""
    return {k: v for k, v in values.items() if v not in ("", None)}


def _change(current: str, previous: str) -> dict[str, Any]:
    now, before = Decimal(current), Decimal(previous)
    cent = Decimal("0.01")
    percent = str(((now - before) / abs(before) * 100).quantize(Decimal("0.1"), ROUND_HALF_UP)) if before else None
    return _clean(diferencia=str((now - before).quantize(cent)), variacion_porcentual=percent)


def _range(start: date, end: date) -> dict[str, str]:
    return {"desde": start.isoformat(), "hasta": end.isoformat()}


def _between(start: date, end: date) -> dict[str, str]:
    """The protos' ``from``/``to`` fields (``from`` is a reserved word in Python)."""
    return {"from": start.isoformat(), "to": end.isoformat()}


# -------------------------------------------------------------------------------------------------------------- sales

async def _sales_totals(ctx: Context, start: date, end: date):
    return (await ctx.call("list_sales", sale_pb2.ListSalesRequest(size=1, **_between(start, end)))).summary


async def sales_summary(ctx: Context, a: ComparablePeriod) -> Result:
    def view(t, start, end):
        return {**_range(start, end), "total": t.total, "contado": t.cash, "credito": t.credit, "facturas": t.count,
                "ticket_promedio": t.average_ticket, "por_cobrar": t.outstanding}

    t = await _sales_totals(ctx, a.desde, a.hasta)
    data = {"moneda": "RD$", "periodo": view(t, a.desde, a.hasta)}
    if a.comparar_desde and a.comparar_hasta:
        p = await _sales_totals(ctx, a.comparar_desde, a.comparar_hasta)
        data |= {"comparado_con": view(p, a.comparar_desde, a.comparar_hasta), "cambio": _change(t.total, p.total)}
    return Result(data, [Link("Ver ventas", f"/sales?from={a.desde}&to={a.hasta}")],
                  empty=t.count == 0 and "comparado_con" not in data)


class SalesListArgs(Period):
    buscar: Text | None = Field(default=None, description="Número de factura o nombre del cliente")
    orden: Literal["recientes", "mayor_importe"] = "recientes"


async def sales_list(ctx: Context, a: SalesListArgs) -> Result:
    sort = sale_pb2.SALE_SORT_TOTAL_DESC if a.orden == "mayor_importe" else sale_pb2.SALE_SORT_ISSUE_DATE_DESC
    r = await ctx.call("list_sales", sale_pb2.ListSalesRequest(
        size=ROWS, query=a.buscar or "", sort=sort, **_between(a.desde, a.hasta)))
    return Result({
        "moneda": "RD$", **_range(a.desde, a.hasta), "encontradas": r.page.total_elements,
        "total_de_todas": r.summary.total,
        "ventas": [_clean(factura=s.number, cliente=s.customer_name, fecha=s.issue_date, total=s.total,
                          acreditado=_credited(s), saldo=s.balance, condicion=_CONDITION.get(s.payment_condition),
                          estado=_PAYMENT.get(s.payment_status)) for s in r.sales],
    }, [Link("Ver ventas", f"/sales?from={a.desde}&to={a.hasta}")], empty=not r.sales)


# ------------------------------------------------------------------------------------------------------------ analytics

async def daily_sales(ctx: Context, a: Period) -> Result:
    r = await ctx.call("get_daily_sales", analytics_pb2.AnalyticsRangeRequest(**_between(a.desde, a.hasta)))
    best = max(r.days, key=lambda d: Decimal(d.total), default=None)
    return Result({
        "moneda": "RD$", **_range(a.desde, a.hasta), "dias_sin_ventas_se_omiten": True,
        "mejor_dia": best and {"dia": best.day, "total": best.total},
        "dias": [{"dia": d.day, "total": d.total, "facturas": d.count} for d in r.days],
    }, [Link("Ver dashboard", f"/dashboard?from={a.desde}&to={a.hasta}")], empty=not r.days)


class TopArgs(Period):
    cantidad: Annotated[int, Field(ge=1, le=20)] = 5
    tipo: Literal["todos", "productos", "servicios"] = "todos"


async def top_products(ctx: Context, a: TopArgs) -> Result:
    kind = {"todos": analytics_pb2.ITEM_TYPE_UNSPECIFIED, "productos": analytics_pb2.ITEM_TYPE_PRODUCT,
            "servicios": analytics_pb2.ITEM_TYPE_SERVICE}[a.tipo]
    r = await ctx.call("get_top_products", analytics_pb2.TopProductsRequest(
        limit=a.cantidad, item_type=kind, **_between(a.desde, a.hasta)))
    return Result({
        "moneda": "RD$", **_range(a.desde, a.hasta), "orden": "de mayor a menor importe vendido",
        "productos": [{"nombre": p.product_name, "cantidad": p.quantity, "total": p.total} for p in r.products],
    }, [Link("Ver dashboard", f"/dashboard?from={a.desde}&to={a.hasta}")], empty=not r.products)


async def sales_projection(ctx: Context, _: NoArgs) -> Result:
    p = await ctx.call("get_sales_projection", analytics_pb2.SalesProjectionRequest())
    projected = p.projected if p.HasField("projected") else None
    return Result(_clean(
        moneda="RD$", mes_hasta=p.month.to, calculado_al=p.as_of, vendido_hasta_hoy=p.actual, cierre_estimado=projected,
        mes_anterior_completo=p.previous_month,
        cambio_estimado_frente_al_mes_anterior=projected and _change(projected, p.previous_month),
        nota=None if projected else "Hacen falta al menos 14 días de historial para estimar el cierre",
    ), [Link("Ver dashboard", "/dashboard")])


async def _alerts(ctx: Context) -> dict[str, Any]:
    r = await ctx.call("get_alerts", analytics_pb2.AlertsRequest())

    async def name(customer_id: str) -> str:
        if not ctx.access.allows({"CUSTOMERS_READ"}):
            return "Cliente sin nombre visible"
        try:
            return (await ctx.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=customer_id))).full_name
        except (BackendDenied, BackendNotFound, BackendUnavailable):
            return "Cliente no disponible"

    names = await asyncio.gather(*(name(c.customer_id) for c in r.inactive_customers))
    drop = r.sales_drop if r.HasField("sales_drop") else None
    return {
        "caida_de_ventas": drop and {"desde": getattr(drop.period, "from"), "hasta": drop.period.to,
                                     "vendido": drop.total, "esperado": drop.expected},
        "ventas_evaluadas": r.sales_evaluated,
        "clientes_que_dejaron_de_comprar": r.inactive_customer_count,
        "principales": [{"cliente": n, "ultima_compra": c.last_purchase, "dias_sin_comprar": c.days_since,
                         "compraba_cada_dias": c.usual_interval_days, "comprado_ultimo_ano": c.total}
                        for n, c in zip(names, r.inactive_customers, strict=True)],
    }


async def alerts(ctx: Context, _: NoArgs) -> Result:
    return Result({"moneda": "RD$", **await _alerts(ctx)}, [Link("Ver dashboard", "/dashboard")])


async def period_result(ctx: Context, a: Period) -> Result:
    r = await ctx.call("get_summary", analytics_pb2.AnalyticsRangeRequest(**_between(a.desde, a.hasta)))
    return Result({
        "moneda": "RD$", **_range(a.desde, a.hasta), "ventas": r.sales.total, "itbis_en_ventas": r.sales.itbis,
        "compras_de_mercancia": r.purchases.purchases, "gastos": r.purchases.expenses, "activos": r.purchases.assets,
        "neto": r.net, "nota": "neto = ventas facturadas - (compras + gastos + activos). No es la ganancia.",
    }, [Link("Ver dashboard", f"/dashboard?from={a.desde}&to={a.hasta}")],
        empty=r.sales.count == 0 and r.purchases.count == 0)


# ------------------------------------------------------------------------------------------------ income and expenses

class MovementArgs(ComparablePeriod):
    tipo: Literal["todos", "ingresos", "egresos"] = "todos"


def _category(code):
    """None in an internal transfer."""
    return movement_pb2.MovementCategory.Name(code).removeprefix("MOVEMENT_CATEGORY_") if code else None


async def movements(ctx: Context, a: MovementArgs) -> Result:
    kind = {"todos": movement_pb2.MOVEMENT_TYPE_UNSPECIFIED, "ingresos": movement_pb2.MOVEMENT_TYPE_INCOME,
            "egresos": movement_pb2.MOVEMENT_TYPE_EXPENSE}[a.tipo]

    async def fetch(start, end, size):
        return await ctx.call("list_movements", movement_pb2.ListMovementsRequest(
            size=size, type=kind, **_between(start, end)))

    def view(s, start, end):
        return {**_range(start, end), "ingresos": s.income, "egresos": s.expense, "neto": s.net}

    r = await fetch(a.desde, a.hasta, ROWS)
    data = {
        "moneda": "RD$", "periodo": view(r.summary, a.desde, a.hasta),
        "egresos_por_categoria": [{"categoria": _category(c.category), "total": c.total}
                                  for c in r.summary.expenses_by_category],
        "movimientos_encontrados": r.page.total_elements,
        "mas_recientes": [_clean(numero=m.number, fecha=m.date, categoria=_category(m.category),
                                 tipo=_MOVEMENT.get(m.type), importe=m.amount,
                                 estado="anulado (no suma)" if m.voided else None) for m in r.movements],
        "nota": "Dinero que entró y salió de verdad; no son las ventas facturadas. El concepto de cada movimiento no "
                "se consulta aquí: se ve en la pantalla de ingresos y egresos. Las categorías vienen como código: "
                "nómbralas en el idioma de la respuesta.",
    }
    if a.comparar_desde and a.comparar_hasta:
        p = (await fetch(a.comparar_desde, a.comparar_hasta, 1)).summary
        data |= {"comparado_con": view(p, a.comparar_desde, a.comparar_hasta),
                 "cambio_ingresos": _change(r.summary.income, p.income),
                 "cambio_egresos": _change(r.summary.expense, p.expense)}
    return Result(data, [Link("Ver ingresos y egresos", f"/movements?from={a.desde}&to={a.hasta}")],
                  empty=not r.movements and "comparado_con" not in data)


# --------------------------------------------------------------------------------------------- invoices and customers

class InvoiceArgs(Args):
    numero: Annotated[str, Field(pattern=r"^[Ff][Aa][Cc]-\d{1,12}$")] | None = Field(
        default=None, description="Número completo, p. ej. FAC-000123")
    cliente_id: Uuid | None = Field(default=None, description="id que devuelve buscar_clientes")

    @model_validator(mode="after")
    def _one(self):
        if (self.numero is None) == (self.cliente_id is None):
            raise ValueError("indica numero o cliente_id, uno de los dos")
        return self


def _credited(row) -> str | None:
    """The invoice's credit notes, if it has any: without them, a 0 balance would look collected."""
    return row.credited if Decimal(row.credited or "0") else None


def _invoice_row(i) -> dict[str, Any]:
    draft = i.status == invoice_pb2.INVOICE_STATUS_DRAFT
    return _clean(id=i.id, factura=i.number, cliente=i.customer_name, fecha=i.issue_date, vence=i.due_date,
                  condicion=_CONDITION.get(i.payment_condition), total=i.total, acreditado=_credited(i),
                  saldo=None if draft else i.balance,
                  estado="borrador" if draft else _PAYMENT.get(i.payment_status))


async def find_invoices(ctx: Context, a: InvoiceArgs) -> Result:
    """No dates or totals on purpose: see the module's rules."""
    if a.numero:
        prefix, digits = a.numero.upper().split("-")
        number = f"{prefix}-{digits.zfill(6)}"
        r = await ctx.call("list_invoices", invoice_pb2.ListInvoicesRequest(size=ROWS, query=number))
        found = [i for i in r.invoices if i.number == number]
    else:
        customer = await ctx.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=a.cliente_id))
        r = await ctx.call("list_invoices", invoice_pb2.ListInvoicesRequest(size=100, query=customer.full_name[:100]))
        found = [i for i in r.invoices if i.customer_id == customer.id]
    links = [Link(f"Ver {found[0].number}", f"/invoices/{found[0].id}")] if len(found) == 1 else [
        Link("Ver facturas", "/invoices")]
    return Result({"moneda": "RD$", "facturas": [_invoice_row(i) for i in found[:ROWS]],
                   "hay_mas": len(found) > ROWS}, links if found else [], empty=not found)


class CustomerArgs(Args):
    nombre: Text


async def find_customers(ctx: Context, a: CustomerArgs) -> Result:
    r = await ctx.call("list_customers", customer_pb2.ListCustomersRequest(size=ROWS, query=a.nombre))
    links = [Link(f"Ver {c.full_name}", f"/customers/{c.id}") for c in r.customers] if len(r.customers) == 1 else []
    return Result({
        "encontrados": r.page.total_elements,
        "clientes": [{"id": c.id, "nombre": c.full_name,
                      "activo": c.status == customer_pb2.CUSTOMER_STATUS_ACTIVE} for c in r.customers],
    }, links, empty=not r.customers)


# ------------------------------------------------------------------------------------------------ accounts receivable

class ReceivableArgs(Args):
    estado: Literal["abiertas", "vencidas", "pago_parcial"] = "abiertas"
    cliente_id: Uuid | None = Field(default=None, description="id que devuelve buscar_clientes")
    orden: Literal["vencimiento", "mayor_saldo"] = "vencimiento"


async def _receivables(ctx: Context, a: ReceivableArgs, size: int = ROWS):
    status = {"abiertas": receivable_pb2.RECEIVABLE_STATUS_FILTER_UNSPECIFIED,
              "vencidas": receivable_pb2.RECEIVABLE_STATUS_FILTER_OVERDUE,
              "pago_parcial": receivable_pb2.RECEIVABLE_STATUS_FILTER_PARTIAL}[a.estado]
    sort = (receivable_pb2.RECEIVABLE_SORT_BALANCE_DESC if a.orden == "mayor_saldo"
            else receivable_pb2.RECEIVABLE_SORT_DUE_DATE_ASC)
    return await ctx.call("list_receivables", receivable_pb2.ListReceivablesRequest(
        size=size, status=status, customer_id=a.cliente_id or "", sort=sort))


def _receivable_row(r) -> dict[str, Any]:
    return {"id": r.invoice_id, "factura": r.invoice_number, "cliente": r.customer_name, "vence": r.due_date,
            "saldo": r.balance, "dias_de_atraso": r.days_overdue}


def _by_customer(r) -> dict[str, Any]:
    """Invoices grouped by customer with their balance already added up, so that the model does not add rows. If the
    query did not bring all the invoices there is no total per customer: they are returned individually."""
    if r.page.total_elements > len(r.receivables):
        return {"facturas": [_receivable_row(x) for x in r.receivables[:ROWS]]}
    names, balances, rows = {}, defaultdict(Decimal), defaultdict(list)
    for i, x in enumerate(r.receivables):
        names[x.customer_id] = x.customer_name
        balances[x.customer_id] += Decimal(x.balance)
        if i < ROWS:
            rows[x.customer_id].append({k: v for k, v in _receivable_row(x).items() if k != "cliente"})
    top = sorted(balances.items(), key=lambda row: row[1], reverse=True)[:ROWS]
    return {"clientes": [{"cliente": names[c], "debe_en_total": str(total)} | (
        {"algunas_facturas": rows[c]} if c in rows else {}) for c, total in top]}


async def receivables(ctx: Context, a: ReceivableArgs) -> Result:
    r = await _receivables(ctx, a, MAX_ROWS)
    s = r.summary
    query = [*(["status=OVERDUE"] if a.estado == "vencidas" else []),
             *([f"customerId={a.cliente_id}"] if a.cliente_id else [])]
    return Result({
        "moneda": "RD$", "facturas_encontradas": r.page.total_elements, "saldo_total": s.outstanding,
        "vencido": s.overdue, "por_vencer": s.current,
        "vencido_por_antiguedad": {"1_a_30_dias": s.d1_30, "31_a_60": s.d31_60, "61_a_90": s.d61_90,
                                   "mas_de_90": s.d90_plus},
        **_by_customer(r),
    }, [Link("Ver cuentas por cobrar", "/receivables" + ("?" + "&".join(query) if query else ""))],
        empty=not r.receivables)


class ReceivableDetailArgs(Args):
    factura_id: Uuid = Field(description="id que devuelven buscar_facturas o cuentas_por_cobrar")


async def receivable_detail(ctx: Context, a: ReceivableDetailArgs) -> Result:
    r = await ctx.call("get_receivable", receivable_pb2.GetReceivableRequest(invoice_id=a.factura_id))
    v = r.receivable
    data = {"moneda": "RD$", **_receivable_row(v), "total": v.total, "cobrado": v.collected,
            "estado": _PAYMENT.get(v.payment_status), **_clean(acreditado=_credited(v))}
    if ctx.access.allows({"PAYMENTS_READ"}):
        data["cobros"] = [_clean(recibo=p.number, fecha=p.payment_date, monto=p.amount, metodo=_METHOD.get(p.method))
                          for p in r.payments]
    return Result(data, [Link(f"Ver {v.invoice_number}", f"/receivables/{v.invoice_id}")])


# ----------------------------------------------------------------------------------------------------------- products

class ProductArgs(Args):
    buscar: Text | None = Field(default=None, description="Nombre o SKU")
    existencias: Literal["todas", "agotado", "bajo", "en_el_minimo"] = "todas"

    @model_validator(mode="after")
    def _something(self):
        if self.buscar is None and self.existencias == "todas":
            raise ValueError("indica buscar o existencias")
        return self


_STOCK_FILTER = {"todas": product_pb2.STOCK_STATUS_UNSPECIFIED, "agotado": product_pb2.STOCK_STATUS_OUT_OF_STOCK,
                 "bajo": product_pb2.STOCK_STATUS_LOW, "en_el_minimo": product_pb2.STOCK_STATUS_AT_MINIMUM}
_STOCK_URL = {"agotado": "OUT_OF_STOCK", "bajo": "LOW", "en_el_minimo": "AT_MINIMUM"}


async def products(ctx: Context, a: ProductArgs) -> Result:
    r = await ctx.call("list_products", product_pb2.ListProductsRequest(
        size=ROWS, query=a.buscar or "", stock_status=_STOCK_FILTER[a.existencias],
        status=product_pb2.PRODUCT_STATUS_ACTIVE))
    rows = [_clean(id=p.id, nombre=p.name, sku=p.sku, precio_sin_itbis=p.price, existencias=p.current_stock,
                   minimo=p.min_stock, estado_existencias=_STOCK.get(p.stock_status)) for p in r.products]
    if len(r.products) == 1:
        link = Link(f"Ver {r.products[0].name}", f"/products/{r.products[0].id}")
    else:
        stock = _STOCK_URL.get(a.existencias)
        link = Link("Ver productos", f"/products?stockStatus={stock}" if stock else "/products")
    return Result({"moneda": "RD$", "encontrados": r.page.total_elements, "productos": rows}, [link] if rows else [],
                  empty=not rows)


class ProductDetailArgs(Args):
    producto_id: Uuid = Field(description="id que devuelve buscar_productos")


async def _product(ctx: Context, product_id: str):
    return await ctx.call("get_product", product_pb2.GetProductRequest(product_id=product_id))


async def product_price(ctx: Context, a: ProductDetailArgs) -> Result:
    p = await _product(ctx, a.producto_id)
    return Result(_clean(moneda="RD$", nombre=p.name, precio_sin_itbis=p.price,
                         tasa_itbis="Exento" if p.tax_exempt else p.tax_rate,
                         precio_con_itbis=p.final_price, existencias=p.current_stock, minimo=p.min_stock,
                         estado_existencias=_STOCK.get(p.stock_status), ubicacion=p.location),
                  [Link(f"Ver {p.name}", f"/products/{p.id}")])


async def product_costs(ctx: Context, a: ProductDetailArgs) -> Result:
    p = await _product(ctx, a.producto_id)
    return Result(_clean(moneda="RD$", nombre=p.name, costo=p.cost, precio_sin_itbis=p.price,
                         beneficio_bruto_por_unidad=p.gross_profit, margen_bruto_porcentual=p.gross_margin,
                         valor_de_las_existencias_al_costo=p.stock_value),
                  [Link(f"Ver {p.name}", f"/products/{p.id}")])


# ------------------------------------------------------------------------------------------------- summary of the day

async def day_briefing(ctx: Context, _: NoArgs) -> Result:
    """Gathers what is pending that the user can see. A section that fails does not prevent showing the others."""
    async def overdue():
        r = await _receivables(ctx, ReceivableArgs(estado="vencidas"), size=5)
        return ({"cantidad": r.page.total_elements, "saldo_vencido": r.summary.overdue,
                 "mas_antiguas": [_receivable_row(x) for x in r.receivables]},
                Link("Ver facturas vencidas", "/receivables?status=OVERDUE"))

    async def stock():
        async def fetch(status):
            return await ctx.call("list_products", product_pb2.ListProductsRequest(
                size=5, stock_status=status, status=product_pb2.PRODUCT_STATUS_ACTIVE))
        out, low = await asyncio.gather(fetch(product_pb2.STOCK_STATUS_OUT_OF_STOCK),
                                        fetch(product_pb2.STOCK_STATUS_LOW))
        return ({"agotados": out.page.total_elements, "bajo_el_minimo": low.page.total_elements,
                 "ejemplos": [{"nombre": p.name, "existencias": p.current_stock, "minimo": p.min_stock}
                              for p in [*out.products, *low.products][:5]]},
                Link("Ver productos", "/products"))

    async def business():
        return await _alerts(ctx), Link("Ver dashboard", "/dashboard")

    sections = {name: run for name, permissions, run in (
        ("facturas_vencidas", {"RECEIVABLES_READ"}, overdue),
        ("existencias", {"PRODUCTS_READ"}, stock),
        ("alertas", {"INSIGHTS_READ"}, business),
    ) if ctx.access.allows(permissions)}
    data: dict[str, Any] = {"moneda": "RD$"}
    links = []
    results = await asyncio.gather(*(run() for run in sections.values()), return_exceptions=True)
    for name, outcome in zip(sections, results, strict=True):
        if isinstance(outcome, BackendDenied | BackendUnavailable):
            data[name] = "no disponible ahora"
        elif isinstance(outcome, BaseException):
            raise outcome
        else:
            data[name], link = outcome
            links.append(link)
    return Result(data, links, empty=not sections)


# ----------------------------------------------------------------------------------------------------------- user guide

class HelpArgs(Args):
    articulo: str = Field(description="id de la lista de la guía de uso")


async def usage_help(ctx: Context, a: HelpArgs) -> Result:
    article = help_guide.BY_ID.get(a.articulo)
    if article is None:
        raise BackendNotFound
    if not ctx.access.allows(article.permissions):
        raise BackendDenied
    question, screen, text = help_article(article, ctx.english)
    return Result({"pregunta": question, "respuesta": text},
                  [Link(f"{'Go to' if ctx.english else 'Ir a'} {screen}", article.path)])


def _tool(name: str, topic: str, permissions: set[str], args: type[Args], run, description: str) -> Tool:
    return Tool(name, topic, frozenset(permissions), " ".join(description.split()), args, run)


TOOLS: tuple[Tool, ...] = (
    _tool("resumen_del_dia", "day", {"COMPANY_READ"}, NoArgs, day_briefing, """
        Lo que conviene atender hoy: facturas vencidas, existencias y alertas, según lo que el usuario puede ver."""),
    _tool("resumen_de_ventas", "sales", {"SALES_READ"}, ComparablePeriod, sales_summary, """
        Total vendido (facturado) en un período, contado y crédito, número de facturas y ticket promedio. Para comparar
        dos períodos usa comparar_desde y comparar_hasta: devuelve la diferencia y el porcentaje ya calculados."""),
    _tool("listar_ventas", "sales", {"SALES_READ"}, SalesListArgs, sales_list, """
        Ventas de un período: las más recientes o las de mayor importe, con búsqueda opcional por cliente."""),
    _tool("ventas_por_dia", "analytics", {"REPORTS_READ"}, Period, daily_sales, """
        Total vendido cada día de un período (máximo 366 días) y el mejor día."""),
    _tool("productos_mas_vendidos", "analytics", {"REPORTS_READ"}, TopArgs, top_products, """
        Productos o servicios más vendidos de un período, por importe."""),
    _tool("proyeccion_del_mes", "insights", {"INSIGHTS_READ"}, NoArgs, sales_projection, """
        Lo vendido este mes hasta hoy, el cierre estimado del mes y el total del mes anterior."""),
    _tool("alertas_del_negocio", "insights", {"INSIGHTS_READ"}, NoArgs, alerts, """
        Caída reciente de ventas y clientes habituales que dejaron de comprar."""),
    _tool("resultado_del_periodo", "analytics", {"REPORTS_READ"}, Period, period_result, """
        Ventas frente a compras, gastos y activos registrados en un período, su neto y el ITBIS facturado."""),
    _tool("ingresos_y_egresos", "finance", {"FINANCE_READ"}, MovementArgs, movements, """
        Dinero que entró y salió en un período, egresos por categoría y movimientos recientes. Admite comparar con otro
        período."""),
    _tool("buscar_facturas", "invoices", {"INVOICES_READ"}, InvoiceArgs, find_invoices, """
        Una factura por su número, o las facturas de un cliente (con el id de buscar_clientes)."""),
    _tool("buscar_clientes", "customers", {"CUSTOMERS_READ"}, CustomerArgs, find_customers, """
        Busca clientes por nombre. Devuelve el id que piden otras herramientas. Si hay varios parecidos, pregunta al
        usuario cuál es."""),
    _tool("cuentas_por_cobrar", "receivables", {"RECEIVABLES_READ"}, ReceivableArgs, receivables, """
        Facturas a crédito con saldo: total pendiente, saldo por cliente, vencido, antigüedad y detalle. Con cliente_id,
        lo que debe ese cliente."""),
    _tool("detalle_de_cuenta_por_cobrar", "receivables", {"RECEIVABLES_READ"}, ReceivableDetailArgs,
          receivable_detail, "Saldo y cobros recibidos de una factura a crédito."),
    _tool("buscar_productos", "products", {"PRODUCTS_READ"}, ProductArgs, products, """
        Busca productos y servicios activos por nombre o SKU, o los que están agotados, bajos o en el mínimo. Precio
        sin ITBIS y existencias."""),
    _tool("precio_y_existencias", "products", {"PRODUCTS_READ"}, ProductDetailArgs, product_price, """
        Precio con y sin ITBIS, existencias y ubicación de un producto."""),
    _tool("costo_y_margen", "costs", {"PRODUCTS_READ", "PRODUCTS_COST_READ"}, ProductDetailArgs, product_costs, """
        Costo, beneficio y margen bruto de un producto, y el valor de sus existencias."""),
    _tool("guia_de_uso", "help", {"COMPANY_READ"}, HelpArgs, usage_help, """
        Explica cómo hacer algo en SaniGest, con los nombres reales de pantallas y botones."""),
)


def allowed_tools(access: Access) -> list[Tool]:
    return [t for t in TOOLS if access.allows(t.permissions)]
