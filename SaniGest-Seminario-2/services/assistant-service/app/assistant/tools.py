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
    return {key: value for key, value in values.items() if value not in ("", None)}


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

async def _sales_totals(context: Context, start: date, end: date):
    return (await context.call("list_sales", sale_pb2.ListSalesRequest(size=1, **_between(start, end)))).summary


async def sales_summary(context: Context, args: ComparablePeriod) -> Result:
    def view(totals, start, end):
        return {
            **_range(start, end),
            "total": totals.total,
            "contado": totals.cash,
            "credito": totals.credit,
            "facturas": totals.count,
            "ticket_promedio": totals.average_ticket,
            "por_cobrar": totals.outstanding,
        }

    totals = await _sales_totals(context, args.desde, args.hasta)
    data = {"moneda": "RD$", "periodo": view(totals, args.desde, args.hasta)}
    if args.comparar_desde and args.comparar_hasta:
        previous = await _sales_totals(context, args.comparar_desde, args.comparar_hasta)
        data |= {
            "comparado_con": view(previous, args.comparar_desde, args.comparar_hasta),
            "cambio": _change(totals.total, previous.total),
        }
    return Result(data, [Link("Ver ventas", f"/sales?from={args.desde}&to={args.hasta}")],
                  empty=totals.count == 0 and "comparado_con" not in data)


class SalesListArgs(Period):
    buscar: Text | None = Field(default=None, description="Número de factura o nombre del cliente")
    orden: Literal["recientes", "mayor_importe"] = "recientes"


async def sales_list(context: Context, args: SalesListArgs) -> Result:
    sort = sale_pb2.SALE_SORT_TOTAL_DESC if args.orden == "mayor_importe" else sale_pb2.SALE_SORT_ISSUE_DATE_DESC
    response = await context.call("list_sales", sale_pb2.ListSalesRequest(
        size=ROWS, query=args.buscar or "", sort=sort, **_between(args.desde, args.hasta)))
    return Result(
        {
            "moneda": "RD$",
            **_range(args.desde, args.hasta),
            "encontradas": response.page.total_elements,
            "total_de_todas": response.summary.total,
            "ventas": [
                _clean(
                    factura=sale.number,
                    cliente=sale.customer_name,
                    fecha=sale.issue_date,
                    total=sale.total,
                    acreditado=_credited(sale),
                    saldo=sale.balance,
                    condicion=_CONDITION.get(sale.payment_condition),
                    estado=_PAYMENT.get(sale.payment_status),
                )
                for sale in response.sales
            ],
        },
        [Link("Ver ventas", f"/sales?from={args.desde}&to={args.hasta}")],
        empty=not response.sales,
    )


# ------------------------------------------------------------------------------------------------------------ analytics

async def daily_sales(context: Context, args: Period) -> Result:
    response = await context.call(
        "get_daily_sales", analytics_pb2.AnalyticsRangeRequest(**_between(args.desde, args.hasta))
    )
    best = max(response.days, key=lambda day: Decimal(day.total), default=None)
    return Result({
        "moneda": "RD$", **_range(args.desde, args.hasta), "dias_sin_ventas_se_omiten": True,
        "mejor_dia": best and {"dia": best.day, "total": best.total},
        "dias": [{"dia": day.day, "total": day.total, "facturas": day.count} for day in response.days],
    }, [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")], empty=not response.days)


class TopArgs(Period):
    cantidad: Annotated[int, Field(ge=1, le=20)] = 5
    tipo: Literal["todos", "productos", "servicios"] = "todos"


async def top_products(context: Context, args: TopArgs) -> Result:
    kind = {"todos": analytics_pb2.ITEM_TYPE_UNSPECIFIED, "productos": analytics_pb2.ITEM_TYPE_PRODUCT,
            "servicios": analytics_pb2.ITEM_TYPE_SERVICE}[args.tipo]
    response = await context.call("get_top_products", analytics_pb2.TopProductsRequest(
        limit=args.cantidad, item_type=kind, **_between(args.desde, args.hasta)))
    return Result(
        {
            "moneda": "RD$",
            **_range(args.desde, args.hasta),
            "orden": "de mayor a menor importe vendido",
            "productos": [
                {"nombre": product.product_name, "cantidad": product.quantity, "total": product.total}
                for product in response.products
            ],
        },
        [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")],
        empty=not response.products,
    )


async def sales_projection(context: Context, _: NoArgs) -> Result:
    projection = await context.call("get_sales_projection", analytics_pb2.SalesProjectionRequest())
    projected = projection.projected if projection.HasField("projected") else None
    return Result(
        _clean(
            moneda="RD$",
            mes_hasta=projection.month.to,
            calculado_al=projection.as_of,
            vendido_hasta_hoy=projection.actual,
            cierre_estimado=projected,
            mes_anterior_completo=projection.previous_month,
            cambio_estimado_frente_al_mes_anterior=projected and _change(projected, projection.previous_month),
            nota=None if projected else "Hacen falta al menos 14 días de historial para estimar el cierre",
        ),
        [Link("Ver dashboard", "/dashboard")],
    )


async def _alerts(context: Context) -> dict[str, Any]:
    response = await context.call("get_alerts", analytics_pb2.AlertsRequest())

    async def load_customer_name(customer_id: str) -> str:
        if not context.access.allows({"CUSTOMERS_READ"}):
            return "Cliente sin nombre visible"
        try:
            return (
                await context.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=customer_id))
            ).full_name
        except (BackendDenied, BackendNotFound, BackendUnavailable):
            return "Cliente no disponible"

    names = await asyncio.gather(
        *(load_customer_name(customer.customer_id) for customer in response.inactive_customers)
    )
    drop = response.sales_drop if response.HasField("sales_drop") else None
    return {
        "caida_de_ventas": drop
        and {
            "desde": getattr(drop.period, "from"),
            "hasta": drop.period.to,
            "vendido": drop.total,
            "esperado": drop.expected,
        },
        "ventas_evaluadas": response.sales_evaluated,
        "clientes_que_dejaron_de_comprar": response.inactive_customer_count,
        "principales": [
            {
                "cliente": customer_name,
                "ultima_compra": customer.last_purchase,
                "dias_sin_comprar": customer.days_since,
                "compraba_cada_dias": customer.usual_interval_days,
                "comprado_ultimo_ano": customer.total,
            }
            for customer_name, customer in zip(names, response.inactive_customers, strict=True)
        ],
    }


async def business_alerts(context: Context, _: NoArgs) -> Result:
    return Result({"moneda": "RD$", **await _alerts(context)}, [Link("Ver dashboard", "/dashboard")])


async def period_result(context: Context, args: Period) -> Result:
    response = await context.call(
        "get_summary", analytics_pb2.AnalyticsRangeRequest(**_between(args.desde, args.hasta))
    )
    return Result(
        {
            "moneda": "RD$",
            **_range(args.desde, args.hasta),
            "ventas": response.sales.total,
            "itbis_en_ventas": response.sales.itbis,
            "compras_de_mercancia": response.purchases.purchases,
            "gastos": response.purchases.expenses,
            "activos": response.purchases.assets,
            "neto": response.net,
            "nota": "neto = ventas facturadas - (compras + gastos + activos). No es la ganancia.",
        },
        [Link("Ver dashboard", f"/dashboard?from={args.desde}&to={args.hasta}")],
        empty=response.sales.count == 0 and response.purchases.count == 0,
    )


# ------------------------------------------------------------------------------------------------ income and expenses

class MovementArgs(ComparablePeriod):
    tipo: Literal["todos", "ingresos", "egresos"] = "todos"


def _category(code):
    """None in an internal transfer."""
    return movement_pb2.MovementCategory.Name(code).removeprefix("MOVEMENT_CATEGORY_") if code else None


async def list_movements(context: Context, args: MovementArgs) -> Result:
    kind = {"todos": movement_pb2.MOVEMENT_TYPE_UNSPECIFIED, "ingresos": movement_pb2.MOVEMENT_TYPE_INCOME,
            "egresos": movement_pb2.MOVEMENT_TYPE_EXPENSE}[args.tipo]

    async def fetch(start, end, size):
        return await context.call("list_movements", movement_pb2.ListMovementsRequest(
            size=size, type=kind, **_between(start, end)))

    def view(summary, start, end):
        return {**_range(start, end), "ingresos": summary.income, "egresos": summary.expense, "neto": summary.net}

    response = await fetch(args.desde, args.hasta, ROWS)
    data = {
        "moneda": "RD$",
        "periodo": view(response.summary, args.desde, args.hasta),
        "egresos_por_categoria": [
            {"categoria": _category(category.category), "total": category.total}
            for category in response.summary.expenses_by_category
        ],
        "movimientos_encontrados": response.page.total_elements,
        "mas_recientes": [
            _clean(
                numero=movement.number,
                fecha=movement.date,
                categoria=_category(movement.category),
                tipo=_MOVEMENT.get(movement.type),
                importe=movement.amount,
                estado="anulado (no suma)" if movement.voided else None,
            )
            for movement in response.movements
        ],
        "nota": "Dinero que entró y salió de verdad; no son las ventas facturadas. El concepto de cada movimiento no "
        "se consulta aquí: se ve en la pantalla de ingresos y egresos. Las categorías vienen como código: "
        "nómbralas en el idioma de la respuesta.",
    }
    if args.comparar_desde and args.comparar_hasta:
        previous = (await fetch(args.comparar_desde, args.comparar_hasta, 1)).summary
        data |= {"comparado_con": view(previous, args.comparar_desde, args.comparar_hasta),
                 "cambio_ingresos": _change(response.summary.income, previous.income),
                 "cambio_egresos": _change(response.summary.expense, previous.expense)}
    return Result(data, [Link("Ver ingresos y egresos", f"/movements?from={args.desde}&to={args.hasta}")],
                  empty=not response.movements and "comparado_con" not in data)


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


def _invoice_row(invoice) -> dict[str, Any]:
    draft = invoice.status == invoice_pb2.INVOICE_STATUS_DRAFT
    return _clean(
        id=invoice.id,
        factura=invoice.number,
        cliente=invoice.customer_name,
        fecha=invoice.issue_date,
        vence=invoice.due_date,
        condicion=_CONDITION.get(invoice.payment_condition),
        total=invoice.total,
        acreditado=_credited(invoice),
        saldo=None if draft else invoice.balance,
        estado="borrador" if draft else _PAYMENT.get(invoice.payment_status),
    )


async def find_invoices(context: Context, args: InvoiceArgs) -> Result:
    """No dates or totals on purpose: see the module's rules."""
    if args.numero:
        prefix, digits = args.numero.upper().split("-")
        number = f"{prefix}-{digits.zfill(6)}"
        response = await context.call("list_invoices", invoice_pb2.ListInvoicesRequest(size=ROWS, query=number))
        found = [invoice for invoice in response.invoices if invoice.number == number]
    else:
        customer = await context.call("get_customer", customer_pb2.GetCustomerRequest(customer_id=args.cliente_id))
        response = await context.call(
            "list_invoices", invoice_pb2.ListInvoicesRequest(size=100, query=customer.full_name[:100])
        )
        found = [invoice for invoice in response.invoices if invoice.customer_id == customer.id]
    links = [Link(f"Ver {found[0].number}", f"/invoices/{found[0].id}")] if len(found) == 1 else [
        Link("Ver facturas", "/invoices")]
    return Result({"moneda": "RD$", "facturas": [_invoice_row(invoice) for invoice in found[:ROWS]],
                   "hay_mas": len(found) > ROWS}, links if found else [], empty=not found)


class CustomerArgs(Args):
    nombre: Text


async def find_customers(context: Context, args: CustomerArgs) -> Result:
    response = await context.call("list_customers", customer_pb2.ListCustomersRequest(size=ROWS, query=args.nombre))
    links = (
        [Link(f"Ver {customer.full_name}", f"/customers/{customer.id}") for customer in response.customers]
        if len(response.customers) == 1
        else []
    )
    return Result(
        {
            "encontrados": response.page.total_elements,
            "clientes": [
                {
                    "id": customer.id,
                    "nombre": customer.full_name,
                    "activo": customer.status == customer_pb2.CUSTOMER_STATUS_ACTIVE,
                }
                for customer in response.customers
            ],
        },
        links,
        empty=not response.customers,
    )


# ------------------------------------------------------------------------------------------------ accounts receivable

class ReceivableArgs(Args):
    estado: Literal["abiertas", "vencidas", "pago_parcial"] = "abiertas"
    cliente_id: Uuid | None = Field(default=None, description="id que devuelve buscar_clientes")
    orden: Literal["vencimiento", "mayor_saldo"] = "vencimiento"


async def _receivables(context: Context, args: ReceivableArgs, size: int = ROWS):
    status = {"abiertas": receivable_pb2.RECEIVABLE_STATUS_FILTER_UNSPECIFIED,
              "vencidas": receivable_pb2.RECEIVABLE_STATUS_FILTER_OVERDUE,
              "pago_parcial": receivable_pb2.RECEIVABLE_STATUS_FILTER_PARTIAL}[args.estado]
    sort = (receivable_pb2.RECEIVABLE_SORT_BALANCE_DESC if args.orden == "mayor_saldo"
            else receivable_pb2.RECEIVABLE_SORT_DUE_DATE_ASC)
    return await context.call("list_receivables", receivable_pb2.ListReceivablesRequest(
        size=size, status=status, customer_id=args.cliente_id or "", sort=sort))


def _receivable_row(receivable) -> dict[str, Any]:
    return {
        "id": receivable.invoice_id,
        "factura": receivable.invoice_number,
        "cliente": receivable.customer_name,
        "vence": receivable.due_date,
        "saldo": receivable.balance,
        "dias_de_atraso": receivable.days_overdue,
    }


def _by_customer(response) -> dict[str, Any]:
    """Invoices grouped by customer with their balance already added up, so that the model does not add rows. If the
    query did not bring all the invoices there is no total per customer: they are returned individually."""
    if response.page.total_elements > len(response.receivables):
        return {"facturas": [_receivable_row(receivable) for receivable in response.receivables[:ROWS]]}
    names, balances, rows = {}, defaultdict(Decimal), defaultdict(list)
    for index, receivable in enumerate(response.receivables):
        names[receivable.customer_id] = receivable.customer_name
        balances[receivable.customer_id] += Decimal(receivable.balance)
        if index < ROWS:
            rows[receivable.customer_id].append(
                {key: value for key, value in _receivable_row(receivable).items() if key != "cliente"}
            )
    top = sorted(balances.items(), key=lambda row: row[1], reverse=True)[:ROWS]
    return {"clientes": [{"cliente": names[customer_id], "debe_en_total": str(total)} | (
        {"algunas_facturas": rows[customer_id]} if customer_id in rows else {}) for customer_id, total in top]}


async def list_receivables(context: Context, args: ReceivableArgs) -> Result:
    response = await _receivables(context, args, MAX_ROWS)
    summary = response.summary
    query = [*(["status=OVERDUE"] if args.estado == "vencidas" else []),
             *([f"customerId={args.cliente_id}"] if args.cliente_id else [])]
    return Result({
        "moneda": "RD$", "facturas_encontradas": response.page.total_elements, "saldo_total": summary.outstanding,
        "vencido": summary.overdue, "por_vencer": summary.current,
        "vencido_por_antiguedad": {"1_a_30_dias": summary.d1_30, "31_a_60": summary.d31_60, "61_a_90": summary.d61_90,
                                   "mas_de_90": summary.d90_plus},
        **_by_customer(response),
    }, [Link("Ver cuentas por cobrar", "/receivables" + ("?" + "&".join(query) if query else ""))],
        empty=not response.receivables)


class ReceivableDetailArgs(Args):
    factura_id: Uuid = Field(description="id que devuelven buscar_facturas o cuentas_por_cobrar")


async def receivable_detail(context: Context, args: ReceivableDetailArgs) -> Result:
    response = await context.call("get_receivable", receivable_pb2.GetReceivableRequest(invoice_id=args.factura_id))
    receivable = response.receivable
    data = {"moneda": "RD$", **_receivable_row(receivable), "total": receivable.total, "cobrado": receivable.collected,
            "estado": _PAYMENT.get(receivable.payment_status), **_clean(acreditado=_credited(receivable))}
    if context.access.allows({"PAYMENTS_READ"}):
        data["cobros"] = [
            _clean(
                recibo=payment.number,
                fecha=payment.payment_date,
                monto=payment.amount,
                metodo=_METHOD.get(payment.method),
            )
            for payment in response.payments
        ]
    return Result(data, [Link(f"Ver {receivable.invoice_number}", f"/receivables/{receivable.invoice_id}")])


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


async def list_products(context: Context, args: ProductArgs) -> Result:
    response = await context.call("list_products", product_pb2.ListProductsRequest(
        size=ROWS, query=args.buscar or "", stock_status=_STOCK_FILTER[args.existencias],
        status=product_pb2.PRODUCT_STATUS_ACTIVE))
    rows = [
        _clean(
            id=product.id,
            nombre=product.name,
            sku=product.sku,
            precio_sin_itbis=product.price,
            existencias=product.current_stock,
            minimo=product.min_stock,
            estado_existencias=_STOCK.get(product.stock_status),
        )
        for product in response.products
    ]
    if len(response.products) == 1:
        link = Link(f"Ver {response.products[0].name}", f"/products/{response.products[0].id}")
    else:
        stock = _STOCK_URL.get(args.existencias)
        link = Link("Ver productos", f"/products?stockStatus={stock}" if stock else "/products")
    return Result(
        {"moneda": "RD$", "encontrados": response.page.total_elements, "productos": rows},
        [link] if rows else [],
        empty=not rows,
    )


class ProductDetailArgs(Args):
    producto_id: Uuid = Field(description="id que devuelve buscar_productos")


async def _product(context: Context, product_id: str):
    return await context.call("get_product", product_pb2.GetProductRequest(product_id=product_id))


async def product_price(context: Context, args: ProductDetailArgs) -> Result:
    product = await _product(context, args.producto_id)
    return Result(
        _clean(
            moneda="RD$",
            nombre=product.name,
            precio_sin_itbis=product.price,
            tasa_itbis="Exento" if product.tax_exempt else product.tax_rate,
            precio_con_itbis=product.final_price,
            existencias=product.current_stock,
            minimo=product.min_stock,
            estado_existencias=_STOCK.get(product.stock_status),
            ubicacion=product.location,
        ),
        [Link(f"Ver {product.name}", f"/products/{product.id}")],
    )


async def product_costs(context: Context, args: ProductDetailArgs) -> Result:
    product = await _product(context, args.producto_id)
    return Result(_clean(moneda="RD$", nombre=product.name, costo=product.cost, precio_sin_itbis=product.price,
                         beneficio_bruto_por_unidad=product.gross_profit, margen_bruto_porcentual=product.gross_margin,
                         valor_de_las_existencias_al_costo=product.stock_value),
                  [Link(f"Ver {product.name}", f"/products/{product.id}")])


# ------------------------------------------------------------------------------------------------- summary of the day

async def day_briefing(context: Context, _: NoArgs) -> Result:
    """Gathers what is pending that the user can see. A section that fails does not prevent showing the others."""
    async def load_overdue():
        response = await _receivables(context, ReceivableArgs(estado="vencidas"), size=5)
        return ({"cantidad": response.page.total_elements, "saldo_vencido": response.summary.overdue,
                 "mas_antiguas": [_receivable_row(receivable) for receivable in response.receivables]},
                Link("Ver facturas vencidas", "/receivables?status=OVERDUE"))

    async def load_stock():
        async def fetch(status):
            return await context.call("list_products", product_pb2.ListProductsRequest(
                size=5, stock_status=status, status=product_pb2.PRODUCT_STATUS_ACTIVE))
        out, low = await asyncio.gather(fetch(product_pb2.STOCK_STATUS_OUT_OF_STOCK),
                                        fetch(product_pb2.STOCK_STATUS_LOW))
        return (
            {
                "agotados": out.page.total_elements,
                "bajo_el_minimo": low.page.total_elements,
                "ejemplos": [
                    {"nombre": product.name, "existencias": product.current_stock, "minimo": product.min_stock}
                    for product in [*out.products, *low.products][:5]
                ],
            },
            Link("Ver productos", "/products"),
        )

    async def load_business():
        return await _alerts(context), Link("Ver dashboard", "/dashboard")

    sections = {name: run for name, permissions, run in (
        ("facturas_vencidas", {"RECEIVABLES_READ"}, load_overdue),
        ("existencias", {"PRODUCTS_READ"}, load_stock),
        ("alertas", {"INSIGHTS_READ"}, load_business),
    ) if context.access.allows(permissions)}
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


async def usage_help(context: Context, args: HelpArgs) -> Result:
    article = help_guide.BY_ID.get(args.articulo)
    if article is None:
        raise BackendNotFound
    if not context.access.allows(article.permissions):
        raise BackendDenied
    question, screen, text = help_article(article, context.english)
    return Result({"pregunta": question, "respuesta": text},
                  [Link(f"{'Go to' if context.english else 'Ir a'} {screen}", article.path)])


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
    _tool("alertas_del_negocio", "insights", {"INSIGHTS_READ"}, NoArgs, business_alerts, """
        Caída reciente de ventas y clientes habituales que dejaron de comprar."""),
    _tool("resultado_del_periodo", "analytics", {"REPORTS_READ"}, Period, period_result, """
        Ventas frente a compras, gastos y activos registrados en un período, su neto y el ITBIS facturado."""),
    _tool("ingresos_y_egresos", "finance", {"FINANCE_READ"}, MovementArgs, list_movements, """
        Dinero que entró y salió en un período, egresos por categoría y movimientos recientes. Admite comparar con otro
        período."""),
    _tool("buscar_facturas", "invoices", {"INVOICES_READ"}, InvoiceArgs, find_invoices, """
        Una factura por su número, o las facturas de un cliente (con el id de buscar_clientes)."""),
    _tool("buscar_clientes", "customers", {"CUSTOMERS_READ"}, CustomerArgs, find_customers, """
        Busca clientes por nombre. Devuelve el id que piden otras herramientas. Si hay varios parecidos, pregunta al
        usuario cuál es."""),
    _tool("cuentas_por_cobrar", "receivables", {"RECEIVABLES_READ"}, ReceivableArgs, list_receivables, """
        Facturas a crédito con saldo: total pendiente, saldo por cliente, vencido, antigüedad y detalle. Con cliente_id,
        lo que debe ese cliente."""),
    _tool("detalle_de_cuenta_por_cobrar", "receivables", {"RECEIVABLES_READ"}, ReceivableDetailArgs,
          receivable_detail, "Saldo y cobros recibidos de una factura a crédito."),
    _tool("buscar_productos", "products", {"PRODUCTS_READ"}, ProductArgs, list_products, """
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
    return [tool for tool in TOOLS if access.allows(tool.permissions)]
