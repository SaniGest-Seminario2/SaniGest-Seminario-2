"""Temas del asistente: de qué se puede hablar, qué permisos exige cada uno y qué preguntas sugerir.

Las sugerencias salen de aquí y de los permisos vigentes, nunca del modelo: así no se ofrece algo que después se va a
negar, y un cambio de rol o una herramienta nueva las actualiza solas.
"""

from dataclasses import dataclass

from app.assistant import help_guide
from app.clients.company_permissions import Access

MAX_STARTERS = 4
MAX_ALTERNATIVES = 3


@dataclass(frozen=True)
class Suggestion:
    label: str
    prompt: str = ""        # vacío: el mismo texto del botón
    complete: bool = True   # False: falta un dato y el usuario lo escribe

    @property
    def text(self) -> str:
        return self.prompt or self.label


@dataclass(frozen=True)
class Topic:
    id: str
    name: str
    permissions: frozenset[str]
    suggestions: tuple[Suggestion, ...]
    related: tuple[str, ...] = ()   # qué ofrecer si se niega este tema, en orden


def _topic(id: str, name: str, permissions: set[str], suggestions: list[Suggestion], related: list[str]) -> Topic:
    return Topic(id, name, frozenset(permissions), tuple(suggestions), tuple(related))


INSIGHTS = "insights"
TOPICS: tuple[Topic, ...] = (
    _topic("day", "Resumen del día", {"COMPANY_READ"}, [
        Suggestion("¿Qué debo atender hoy?"),
    ], []),
    _topic("sales", "Ventas", {"SALES_READ"}, [
        Suggestion("¿Cuánto vendimos este mes?"),
        Suggestion("¿Vendimos más que el mes pasado?"),
        Suggestion("¿Cuáles fueron las ventas más grandes de este mes?"),
    ], ["invoices", "receivables", "products"]),
    _topic("analytics", "Más vendidos y resultado del período", {"REPORTS_READ"}, [
        Suggestion("¿Cuáles son los productos más vendidos?"),
        Suggestion("¿Vendimos más de lo que gastamos este mes?"),
    ], ["sales", "products", "receivables"]),
    _topic(INSIGHTS, "Proyección y alertas", {"INSIGHTS_READ"}, [
        Suggestion("¿Cómo vamos a cerrar el mes?"),
        Suggestion("¿Qué clientes dejaron de comprar?"),
    ], ["analytics", "sales", "products"]),
    _topic("finance", "Ingresos y egresos", {"FINANCE_READ"}, [
        Suggestion("¿Cuánto entró y salió este mes?"),
        Suggestion("¿En qué gastamos más este mes?"),
    ], ["receivables", "invoices"]),
    _topic("receivables", "Cobros pendientes", {"RECEIVABLES_READ"}, [
        Suggestion("¿Qué facturas están vencidas?"),
        Suggestion("¿Cuánto debe un cliente?", "¿Cuánto debe el cliente ", complete=False),
    ], ["invoices", "customers"]),
    _topic("invoices", "Facturas", {"INVOICES_READ"}, [
        Suggestion("Buscar una factura", "Busca la factura FAC-", complete=False),
        Suggestion("Facturas de un cliente", "¿Qué facturas tiene el cliente ", complete=False),
    ], ["receivables", "products"]),
    _topic("customers", "Clientes", {"CUSTOMERS_READ"}, [
        Suggestion("Buscar un cliente", "Busca el cliente ", complete=False),
    ], ["receivables", "invoices"]),
    _topic("products", "Productos y existencias", {"PRODUCTS_READ"}, [
        Suggestion("¿Qué productos se están agotando?"),
        Suggestion("Precio y existencias de un producto", "¿Qué precio tiene y cuánto queda de ", complete=False),
    ], ["invoices", "receivables"]),
    _topic("costs", "Costos y márgenes", {"PRODUCTS_READ", "PRODUCTS_COST_READ"}, [
        Suggestion("Costo y margen de un producto", "¿Qué costo y margen tiene ", complete=False),
    ], ["products"]),
)
HELP = "help"
HELP_NAME = "Cómo usar SaniGest"
BY_ID = {t.id: t for t in TOPICS}
TOPIC_IDS = (*BY_ID, HELP)

# Permisos que se consultan en cada pregunta: los de los temas y los de la guía de uso.
PERMISSIONS = frozenset().union(*(t.permissions for t in TOPICS), *(a.permissions for a in help_guide.ARTICLES))


def allowed_topics(access: Access) -> list[Topic]:
    """Temas permitidos, con la guía de uso al final."""
    topics = [t for t in TOPICS if access.allows(t.permissions)]
    articles = help_guide.allowed(access)
    if articles:
        topics.append(Topic(HELP, HELP_NAME, frozenset(), tuple(Suggestion(a.question) for a in articles)))
    return topics


def denied_topics(access: Access) -> list[Topic]:
    return [t for t in TOPICS if not access.allows(t.permissions)]


def needs_plan(access: Access, topic: Topic) -> bool:
    """El rol lo incluye (los mismos que ``REPORTS_READ``), pero el plan de la empresa no."""
    return topic.id == INSIGHTS and not access.allows(topic.permissions) and access.allows({"REPORTS_READ"})


def starters(access: Access) -> list[Suggestion]:
    """Primera pregunta de los primeros temas; si son pocos, se completa con la guía de uso."""
    return [t.suggestions[0] for t in allowed_topics(access)][:MAX_STARTERS]


def alternatives(access: Access, topic_id: str | None) -> list[Suggestion]:
    """Qué ofrecer en lugar de ``topic_id``: primero los temas relacionados, luego los demás permitidos."""
    allowed = {t.id: t for t in allowed_topics(access) if t.id != topic_id}
    related = BY_ID[topic_id].related if topic_id in BY_ID else ()
    order = [*(r for r in related if r in allowed), *(i for i in allowed if i not in related)]
    return [allowed[i].suggestions[0] for i in order][:MAX_ALTERNATIVES]
