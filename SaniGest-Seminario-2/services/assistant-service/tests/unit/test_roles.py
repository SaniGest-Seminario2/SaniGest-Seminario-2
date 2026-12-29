"""Cada rol, contra servicios que niegan como los reales: qué se le ofrece y qué puede llegar a ver."""

import json
from datetime import date

import pytest

from app.assistant import catalog, help_guide
from app.assistant.prompt import system_prompt
from app.assistant.tools import TOOLS, Context, allowed_tools
from app.clients.backends import BackendDenied, Caller
from app.clients.company_permissions import Access
from app.grpc.generated import receivable_pb2
from tests.fakes import CUSTOMER, INVOICE, MATRIX, PRODUCT, ROLES, RPC_PERMISSION, SECRETS, FakeBackends, access

CALLER = Caller(10, "Bearer x")
MONTH = {"desde": "2026-12-01", "hasta": "2026-12-24"}
ARGS = {
    "resumen_del_dia": {}, "resumen_de_ventas": MONTH, "listar_ventas": MONTH, "ventas_por_dia": MONTH,
    "productos_mas_vendidos": MONTH, "proyeccion_del_mes": {}, "alertas_del_negocio": {},
    "resultado_del_periodo": MONTH, "ingresos_y_egresos": MONTH, "buscar_facturas": {"cliente_id": CUSTOMER},
    "buscar_clientes": {"nombre": "ana"}, "cuentas_por_cobrar": {},
    "detalle_de_cuenta_por_cobrar": {"factura_id": INVOICE}, "buscar_productos": {"buscar": "papel"},
    "precio_y_existencias": {"producto_id": PRODUCT}, "costo_y_margen": {"producto_id": PRODUCT},
}
SALES = {"resumen_de_ventas", "listar_ventas"}
REPORTS = {"ventas_por_dia", "productos_mas_vendidos", "proyeccion_del_mes", "alertas_del_negocio",
           "resultado_del_periodo"}
COMMON = {"resumen_del_dia", "guia_de_uso", "buscar_productos", "precio_y_existencias"}
BILLING = {"buscar_facturas", "buscar_clientes", "cuentas_por_cobrar", "detalle_de_cuenta_por_cobrar"}
FULL = {t.name for t in TOOLS}


def test_the_documented_matrix_was_read():
    assert (len(MATRIX["OWNER"]), len(MATRIX["CASHIER"]), len(MATRIX["VIEWER"])) == (62, 8, 16)


@pytest.mark.parametrize("role, tools", [
    ("OWNER", FULL), ("ADMIN", FULL), ("ACCOUNTANT", FULL), ("VIEWER", FULL),
    ("BILLER", COMMON | BILLING | SALES),
    ("CASHIER", COMMON | BILLING),
    ("SELLER", COMMON | BILLING),
    ("PURCHASING_MANAGER", COMMON | {"costo_y_margen"}),
])
def test_tools_offered_to_each_role(role, tools):
    assert {t.name for t in allowed_tools(access(role))} == tools


def test_the_basic_plan_hides_only_projection_and_alerts_and_does_not_blame_the_role():
    basic = Access("OWNER", MATRIX["OWNER"] - {"INSIGHTS_READ"})
    assert FULL - {t.name for t in allowed_tools(basic)} == {"proyeccion_del_mes", "alertas_del_negocio"}
    assert "(tema: insights; lo incluye el plan Pro)" in system_prompt(basic, date(2026, 12, 24))
    assert "lo incluye el plan Pro)" not in system_prompt(access("CASHIER"), date(2026, 12, 24))


@pytest.mark.parametrize("role", ROLES)
async def test_every_offered_tool_works_and_leaks_no_personal_data(role):
    """Ofrecer una herramienta que el servicio después niega sería una promesa falsa."""
    for tool in allowed_tools(access(role)):
        if tool.name == "guia_de_uso":
            continue
        ctx = Context(FakeBackends(role), CALLER, access(role), date(2026, 12, 24))
        result = await tool.run(ctx, tool.args.model_validate(ARGS[tool.name]))
        sent = json.dumps(result.data, ensure_ascii=False)
        assert not result.empty, tool.name
        assert not [s for s in SECRETS if s in sent], tool.name
        assert "no disponible" not in sent, tool.name


@pytest.mark.parametrize("role", ["CASHIER", "BILLER", "SELLER"])
async def test_costs_never_reach_roles_without_the_permission(role):
    for name in ("buscar_productos", "precio_y_existencias", "resumen_del_dia"):
        tool = next(t for t in TOOLS if t.name == name)
        ctx = Context(FakeBackends(role), CALLER, access(role), date(2026, 12, 24))
        result = await tool.run(ctx, tool.args.model_validate(ARGS[name]))
        assert "77.77" not in json.dumps(result.data)


async def test_a_cashier_cannot_rebuild_the_company_sales():
    backends = FakeBackends("CASHIER")
    ctx = Context(backends, CALLER, access("CASHIER"), date(2026, 12, 24))
    seen = ""
    for tool in allowed_tools(access("CASHIER")):
        if tool.name in ARGS:
            seen += json.dumps((await tool.run(ctx, tool.args.model_validate(ARGS[tool.name]))).data)
        # Ninguna herramienta suya admite un rango de fechas: no hay listado "de este mes" que sumar.
        assert not {"desde", "hasta"} & set(tool.args.model_fields), tool.name
    assert "999999.00" not in seen and "888888.00" not in seen
    assert not {"list_sales", "get_summary", "get_alerts", "list_movements"} & set(backends.names())
    receivables = [r for n, r in backends.requests if n == "list_receivables"]
    assert receivables and not any(r.include_paid or r.status == 3 for r in receivables)  # 3 = PAID


async def test_sales_total_of_invoices_is_not_forwarded_to_anyone():
    tool = next(t for t in TOOLS if t.name == "buscar_facturas")
    ctx = Context(FakeBackends("OWNER"), CALLER, access("OWNER"), date(2026, 12, 24))
    result = await tool.run(ctx, tool.args.model_validate({"cliente_id": CUSTOMER}))
    assert [f["factura"] for f in result.data["facturas"]] == ["FAC-000001"]  # la de otro cliente no entra
    assert result.data["facturas"][0]["acreditado"] == "50.00"


@pytest.mark.parametrize("role", ROLES)
def test_suggestions_are_always_answerable(role):
    a = access(role)
    tool_topics = {t.topic for t in allowed_tools(a)}
    topics = catalog.allowed_topics(a)
    assert {t.id for t in topics} <= tool_topics
    allowed = {s for t in topics for s in t.suggestions}
    assert 2 <= len(catalog.starters(a)) <= catalog.MAX_STARTERS
    assert set(catalog.starters(a)) <= allowed
    for topic in (*catalog.TOPIC_IDS, None):
        options = catalog.alternatives(a, topic)
        assert options and set(options) <= allowed, topic


def test_a_denied_cashier_gets_close_alternatives():
    labels = [s.label for s in catalog.alternatives(access("CASHIER"), "sales")]
    assert labels == ["Buscar una factura", "¿Qué facturas están vencidas?", "¿Qué productos se están agotando?"]


@pytest.mark.parametrize("role, included, excluded", [
    (
        "CASHIER",
        {"registrar_cobro", "abrir_caja"},
        {"crear_factura", "fiar", "invitar_usuario", "registrar_movimiento"},
    ),
    ("SELLER", {"punto_de_venta", "fiar", "abrir_caja", "registrar_cobro"}, {"crear_producto", "invitar_usuario"}),
    ("BILLER", {"crear_factura", "crear_cliente"}, {"registrar_cobro", "invitar_usuario"}),
    ("VIEWER", set(), {a.id for a in help_guide.ARTICLES}),
])
def test_help_only_explains_what_the_role_can_do(role, included, excluded):
    ids = {a.id for a in help_guide.allowed(access(role))}
    assert included <= ids and not excluded & ids


async def test_help_article_is_denied_even_if_the_model_asks_for_it():
    tool = next(t for t in TOOLS if t.name == "guia_de_uso")
    ctx = Context(FakeBackends("CASHIER"), CALLER, access("CASHIER"), date(2026, 12, 24))
    with pytest.raises(BackendDenied):
        await tool.run(ctx, tool.args.model_validate({"articulo": "invitar_usuario"}))


def test_catalog_checks_every_permission_it_uses():
    used = set().union(*(t.permissions for t in TOOLS)) | set(RPC_PERMISSION.values())
    assert used <= catalog.PERMISSIONS <= MATRIX["OWNER"]
    assert len(catalog.PERMISSIONS) <= 50  # máximo de CheckPermissions


async def test_balance_by_customer_is_added_by_the_service_or_not_given():
    def invoice(customer, name, balance):
        return receivable_pb2.ReceivableSummary(customer_id=customer, customer_name=name, balance=balance)

    rows = [invoice("a", "Ana", "10.10"), invoice("b", "Luis", "15.00"), invoice("a", "Ana", "10.20")]
    tool = next(t for t in TOOLS if t.name == "cuentas_por_cobrar")
    by_customer = [{"cliente": "Ana", "debe_en_total": "20.30"}, {"cliente": "Luis", "debe_en_total": "15.00"}]
    for total, expected in ((3, by_customer), (101, None)):
        backends = FakeBackends("CASHIER")
        backends.list_receivables = lambda _, n=total: receivable_pb2.ListReceivablesResponse(
            receivables=rows, page={"total_elements": n})
        ctx = Context(backends, CALLER, access("CASHIER"), date(2026, 12, 24))
        given = (await tool.run(ctx, tool.args())).data.get("clientes")
        assert expected == (given and [{k: c[k] for k in ("cliente", "debe_en_total")} for c in given])
