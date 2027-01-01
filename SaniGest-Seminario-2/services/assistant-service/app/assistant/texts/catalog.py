"""Assistant topics: what can be talked about, which permissions each one requires and which questions to suggest.

The suggestions come from here and from the current permissions, never from the model: that way nothing is offered
that will later be denied, and a role change or a new tool updates them on its own.
"""

from dataclasses import dataclass

from app.assistant.texts import help_guide
from app.security.access import Access

MAX_STARTERS = 4
MAX_ALTERNATIVES = 3


@dataclass(frozen=True)
class Suggestion:
    label: str
    prompt: str = ""        # empty: the same as the button's text
    complete: bool = True   # False: something is missing and the user types it

    @property
    def text(self) -> str:
        return self.prompt or self.label


@dataclass(frozen=True)
class Topic:
    id: str
    name: str
    permissions: frozenset[str]
    suggestions: tuple[Suggestion, ...]
    related: tuple[str, ...] = ()   # what to offer if this topic is denied, in order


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
BY_ID = {topic.id: topic for topic in TOPICS}
TOPIC_IDS = (*BY_ID, HELP)

# Permissions checked on every question: those of the topics and those of the user guide.
PERMISSIONS = frozenset().union(
    *(topic.permissions for topic in TOPICS), *(article.permissions for article in help_guide.ARTICLES)
)


def allowed_topics(access: Access) -> list[Topic]:
    """Allowed topics, with the user guide at the end."""
    topics = [topic for topic in TOPICS if access.allows(topic.permissions)]
    articles = help_guide.allowed_articles(access)
    if articles:
        topics.append(Topic(HELP, HELP_NAME, frozenset(), tuple(Suggestion(article.question) for article in articles)))
    return topics


def denied_topics(access: Access) -> list[Topic]:
    return [topic for topic in TOPICS if not access.allows(topic.permissions)]


def needs_plan(access: Access, topic: Topic) -> bool:
    """The role includes it (the same ones as ``REPORTS_READ``), but the company's plan does not."""
    return topic.id == INSIGHTS and not access.allows(topic.permissions) and access.allows({"REPORTS_READ"})


def starter_suggestions(access: Access) -> list[Suggestion]:
    """First question of the first topics; if there are few, it is completed with the user guide."""
    return [topic.suggestions[0] for topic in allowed_topics(access)][:MAX_STARTERS]


def alternative_suggestions(access: Access, topic_id: str | None) -> list[Suggestion]:
    """What to offer instead of ``topic_id``: first the related topics, then the other allowed ones."""
    allowed = {topic.id: topic for topic in allowed_topics(access) if topic.id != topic_id}
    related = BY_ID[topic_id].related if topic_id in BY_ID else ()
    order = [
        *(related_id for related_id in related if related_id in allowed),
        *(allowed_id for allowed_id in allowed if allowed_id not in related),
    ]
    return [allowed[allowed_id].suggestions[0] for allowed_id in order][:MAX_ALTERNATIVES]
