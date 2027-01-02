"""Simulated services and AI model. The permissions per role come from company-service's policy."""

import json
import re
from pathlib import Path
from types import SimpleNamespace as NS

from app.clients.backends import METHODS, BackendDenied
from app.grpc.generated import (
    analytics_pb2,
    company_pb2,
    customer_pb2,
    invoice_pb2,
    movement_pb2,
    product_pb2,
    receivable_pb2,
    sale_pb2,
)
from app.security.access import Access

REPO = Path(__file__).resolve().parents[3]
POLICY = REPO / "services/company-service/src/main/java/com/sanigest/company/policy/CompanyRolePermissions.java"
ROLES = ("OWNER", "ADMIN", "BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER")
CUSTOMER = "11111111-1111-4111-8111-111111111111"
OTHER_CUSTOMER = "22222222-2222-4222-8222-222222222222"
INVOICE = "33333333-3333-4333-8333-333333333333"
PRODUCT = "44444444-4444-4444-8444-444444444444"
# Personal data the services return and that must not reach the model.
SECRETS = ("131246789", "8095551234", "ana@correo.test", "Calle Secreta 5", "REF-BANCO-99", "nota privada",
           "Pago a Juan, cuenta 123456")


def role_matrix() -> dict[str, frozenset[str]]:
    """The real policy, read from CompanyRolePermissions.java so that the tests cannot drift from it."""
    source = re.sub(r"//.*", "", POLICY.read_text(encoding="utf-8"))

    def names(block: str) -> frozenset[str]:
        return frozenset(re.findall(r"[A-Z][A-Z_]+", block))

    constants = {name: names(block) for name, block in
                 re.findall(r"Set<CompanyPermission> ([A-Z_]+) = EnumSet\.of\(([^)]*)\)", source)}
    matrix = {role: names(block) for role, block in
              re.findall(r"policy\.put\(CompanyRole\.([A-Z_]+), EnumSet\.of\(([^)]*)\)", source)}
    matrix |= {role: constants[name] for role, name in
               re.findall(r"policy\.put\(CompanyRole\.([A-Z_]+), ([A-Z_]+)\)", source)}
    # OWNER starts from another set and adds its exclusive permissions.
    base = re.search(r"var owner = EnumSet\.copyOf\(([A-Z_]+)\)", source)
    assert base, f"OWNER's permissions not found in {POLICY}"
    matrix["OWNER"] = constants[base[1]] | frozenset(re.findall(r"owner\.add\(([A-Z_]+)\)", source))
    assert set(matrix) == set(ROLES), f"Roles read from {POLICY}: {sorted(matrix)}"
    return matrix


MATRIX = role_matrix()


def access(role: str) -> Access:
    return Access(role, MATRIX[role])


# Permission each RPC really requires in its service.
RPC_PERMISSION = {
    "get_customer": "CUSTOMERS_READ", "list_customers": "CUSTOMERS_READ", "get_product": "PRODUCTS_READ",
    "list_products": "PRODUCTS_READ", "list_invoices": "INVOICES_READ", "list_receivables": "RECEIVABLES_READ",
    "get_receivable": "RECEIVABLES_READ", "list_sales": "SALES_READ", "list_movements": "FINANCE_READ",
    "get_summary": "REPORTS_READ", "get_daily_sales": "REPORTS_READ", "get_top_products": "REPORTS_READ",
    "get_sales_projection": "INSIGHTS_READ", "get_alerts": "INSIGHTS_READ",
}


class FakeBackends:
    """Answers like the real services: denies without the RPC's permission."""

    def __init__(self, role: str):
        self.permissions = MATRIX[role]
        self.role = role
        self.requests: list[tuple[str, object]] = []
        self.fail: dict[str, Exception] = {}

    async def call(self, name, request, caller):
        assert name in METHODS
        request.company_id = caller.company_id
        self.requests.append((name, request))
        if name in self.fail:
            raise self.fail[name]
        if name == "check_permissions":
            return company_pb2.CheckPermissionsResponse(
                role=f"COMPANY_ROLE_{self.role}",
                decisions=[company_pb2.PermissionDecision(permission=permission, allowed=permission in self.permissions)
                           for permission in request.permissions])
        if name in ("use_question", "return_question"):
            return company_pb2.AssistantUsageResponse()
        if RPC_PERMISSION[name] not in self.permissions:
            raise BackendDenied
        return getattr(self, name)(request)

    def names(self) -> list[str]:
        return [name for name, _ in self.requests]

    def get_customer(self, _):
        return customer_pb2.CustomerResponse(id=CUSTOMER, full_name="Ana Pérez", tax_id=SECRETS[0],
                                             primary_phone=SECRETS[1], email=SECRETS[2], address=SECRETS[3],
                                             notes=SECRETS[5])

    def list_customers(self, _):
        customer = customer_pb2.CustomerSummary(id=CUSTOMER, full_name="Ana Pérez", tax_id=SECRETS[0],
                                         primary_phone=SECRETS[1], status="CUSTOMER_STATUS_ACTIVE")
        return customer_pb2.ListCustomersResponse(customers=[customer], page={"total_elements": 1})

    def _costs(self):
        visible = "PRODUCTS_COST_READ" in self.permissions
        return {"cost": "77.77", "gross_profit": "22.23", "gross_margin": "22.23"} if visible else {}

    def get_product(self, _):
        return product_pb2.ProductResponse(id=PRODUCT, name="Papel", price="100.00", final_price="118.00",
                                           tax_rate="18.00", current_stock="3", min_stock="5",
                                           stock_status="STOCK_STATUS_LOW", **self._costs())

    def list_products(self, _):
        cost = self._costs().get("cost", "")
        item = product_pb2.ProductListItem(id=PRODUCT, name="Papel", sku="PAP-1", price="100.00", current_stock="3",
                                           min_stock="5", stock_status="STOCK_STATUS_LOW", cost=cost)
        return product_pb2.ListProductsResponse(products=[item], page={"total_elements": 1})

    def list_invoices(self, _):
        def row(number, customer, id_):
            return invoice_pb2.InvoiceSummary(id=id_, number=number, customer_id=customer, customer_name="Ana Pérez",
                                              issue_date="2026-12-01", total="500.00", credited="50.00",
                                              balance="200.00",
                                              status="INVOICE_STATUS_ISSUED",
                                              payment_status="INVOICE_PAYMENT_STATUS_PARTIAL")
        summary = {"invoiced": "999999.00", "count": 2} if "SALES_READ" in self.permissions else None
        return invoice_pb2.ListInvoicesResponse(
            invoices=[row("FAC-000001", CUSTOMER, INVOICE), row("FAC-000010", OTHER_CUSTOMER, PRODUCT)],
            page={"total_elements": 2}, summary=summary)

    def _receivable(self):
        return receivable_pb2.ReceivableSummary(invoice_id=INVOICE, customer_id=CUSTOMER, invoice_number="FAC-000001",
                                                customer_name="Ana Pérez", due_date="2026-12-10", total="500.00",
                                                collected="300.00", balance="200.00", days_overdue=14)

    def list_receivables(self, _):
        return receivable_pb2.ListReceivablesResponse(
            receivables=[self._receivable()], page={"total_elements": 1},
            summary={"outstanding": "200.00", "overdue": "200.00", "current": "0.00",
                     "collected_in_range": "888888.00"})

    def get_receivable(self, _):
        payment = receivable_pb2.Payment(number="REC-000001", amount="300.00", payment_date="2026-12-05",
                                         method="PAYMENT_METHOD_TRANSFER", reference=SECRETS[4], notes=SECRETS[5])
        return receivable_pb2.ReceivableResponse(receivable=self._receivable(), payments=[payment])

    def list_sales(self, request):
        total = "1200.00" if getattr(request, "from") >= "2026-12-01" else "1000.00"
        sale = sale_pb2.SaleSummary(invoice_id=INVOICE, number="FAC-000001", customer_name="Ana Pérez", total=total)
        return sale_pb2.ListSalesResponse(sales=[sale], page={"total_elements": 1},
                                          summary={"total": total, "count": 3, "average_ticket": "400.00"})

    def list_movements(self, _):
        movement = movement_pb2.Movement(number="MOV-1", date="2026-12-02", concept=SECRETS[6],
                                  category=movement_pb2.MOVEMENT_CATEGORY_RENT,
                                  type="MOVEMENT_TYPE_EXPENSE", amount="50.00")
        return movement_pb2.ListMovementsResponse(movements=[movement], page={"total_elements": 1},
                                                  summary={"income": "300.00", "expense": "50.00", "net": "250.00"})

    def get_summary(self, _):
        return analytics_pb2.SummaryResponse(sales={"count": 1, "total": "1200.00"}, net="1200.00")

    def get_daily_sales(self, _):
        return analytics_pb2.DailySalesResponse(days=[{"day": "2026-12-01", "count": 1, "total": "90.00"},
                                                      {"day": "2026-12-02", "count": 1, "total": "100.00"}])

    def get_top_products(self, _):
        return analytics_pb2.TopProductsResponse(products=[{"product_name": "Papel", "quantity": "2",
                                                           "total": "200.00"}])

    def get_sales_projection(self, _):
        return analytics_pb2.SalesProjectionResponse(actual="1200.00", projected="1500.00", previous_month="1000.00")

    def get_alerts(self, _):
        return analytics_pb2.AlertsResponse(sales_evaluated=True, inactive_customer_count=1,
                                            inactive_customers=[{"customer_id": CUSTOMER, "days_since": 40}])


def text(value: str):
    return NS(type="text", text=value)


def use(name: str, id_: str = "t1", **args):
    return NS(type="tool_use", id=id_, name=name, input=args)


def reply(*content, stop: str | None = None):
    calls = any(block.type == "tool_use" for block in content)
    return NS(content=list(content), stop_reason=stop or ("tool_use" if calls else "end_turn"))


class FakeModel:
    """Claude client with prepared answers; it stores what is sent to it."""

    def __init__(self, *replies):
        self.replies = list(replies)
        self.sent: list[dict] = []
        self.beta = NS(messages=NS(create=self._create))

    async def _create(self, **kwargs):
        self.sent.append(kwargs | {"messages": list(kwargs["messages"])})
        answer = self.replies.pop(0) if len(self.replies) > 1 else self.replies[0]
        if isinstance(answer, Exception):
            raise answer
        return answer

    def tool_names(self) -> set[str]:
        return {tool["name"] for tool in self.sent[0]["tools"]}

    def results(self) -> list[dict]:
        """Tool results the model received, in order."""
        return [{"error": block["is_error"], **json.loads(block["content"])}
                for message in self.sent[-1]["messages"] if isinstance(message["content"], list)
                for block in message["content"] if isinstance(block, dict) and block.get("type") == "tool_result"]
