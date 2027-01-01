"""The tools the model can request and who can use each one."""

from app.assistant.tools.analytics import (
    TopArgs,
    business_alerts,
    daily_sales,
    period_result,
    sales_projection,
    top_products,
)
from app.assistant.tools.arguments import ComparablePeriod, NoArgs, Period
from app.assistant.tools.base import Args, Tool
from app.assistant.tools.briefing import day_briefing
from app.assistant.tools.customers import CustomerArgs, find_customers
from app.assistant.tools.invoices import InvoiceArgs, find_invoices
from app.assistant.tools.movements import MovementArgs, list_movements
from app.assistant.tools.products import ProductArgs, ProductDetailArgs, list_products, product_costs, product_price
from app.assistant.tools.receivables import ReceivableArgs, ReceivableDetailArgs, list_receivables, receivable_detail
from app.assistant.tools.sales import SalesListArgs, sales_list, sales_summary
from app.assistant.tools.usage_help import HelpArgs, usage_help
from app.security.access import Access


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
