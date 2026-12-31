"""Demo data for local development: it runs by itself with ``docker compose up`` (the ``dev-seed`` service in
``compose.override.yml``, which production does not load because it uses ``-f compose.yml -f compose.prod.yml``).

1. In Keycloak (administration API): a public client ``sanigest-dev-seeder`` with *direct grants* and the demo users with their
   email already verified. They only exist locally.
2. Through the gateway, and each thing with the user responsible for it: the company, its settings and its team, the opening
   balances and what happened each day according to ``plan.py``. Each service stores its own data with its own rules (numbers,
   NCF, stock, balances) and
   analytics is filled by the events.

Idempotent and incremental: each document carries an ``Idempotency-Key`` derived from its date, and on later startups only the
days since the last invoice are filled in. It uses only the standard library.
"""

from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import date, timedelta
from decimal import Decimal

from plan import (
    BRANCH,
    BRANCH_STOCK,
    CUSTOMERS,
    ITEMS,
    LOT_ITEMS,
    LOTS,
    OWNER,
    REVALUATION,
    SUPPLIERS,
    TRANSFERS,
    Business,
    Item,
    Line,
    Movement,
    Purchase,
    Sale,
    Settlement,
    SupplierReturn,
    add_months,
    money,
    rnc,
)

KEYCLOAK = os.environ.get("KEYCLOAK_URL", "http://keycloak:8080")
REALM = os.environ.get("KEYCLOAK_REALM", "sanigest")
ADMIN_USER = os.environ["KEYCLOAK_ADMIN_USERNAME"]
ADMIN_PASSWORD = os.environ["KEYCLOAK_ADMIN_PASSWORD"]
API = os.environ.get("GATEWAY_URL", "http://gateway-service:8082").rstrip("/")
API_AUDIENCE = os.environ.get("SANIGEST_API_AUDIENCE", "sanigest-api")
CLIENT_ID = "sanigest-dev-seeder"
EMAIL = os.environ.get("DEV_SEED_EMAIL", "demo@sanigest.local")
PASSWORD = os.environ.get("DEV_SEED_PASSWORD", "SaniGestDemo2026")
# Full months of history before the current one. The last ones are invoiced with e-CF from the fourth month.
MONTHS_BACK = int(os.environ.get("DEV_SEED_MONTHS", "3"))
# "false": only the company with its customers, suppliers, items, accounts and receipts, without a team or anything recorded. It
# takes a minute; the browser tests use it with their own DEV_SEED_EMAIL (the frontend's browser-tests/).
HISTORY = os.environ.get("DEV_SEED_HISTORY", "true").lower() != "false"
# Minimum interval between one user's writes: slightly below the gateway's limit.
WRITE_INTERVAL = 60 / float(os.environ.get("DEV_SEED_WRITES_PER_MINUTE", "55"))

# The company's team: one per role, and the email says which, all with DEV_SEED_PASSWORD. The owner is DEV_SEED_EMAIL.
TEAM = [
    ("admin@sanigest.local", "Andrea", "Polanco", "ADMIN"),
    ("facturador@sanigest.local", "Félix", "Marte", "BILLER"),
    ("cajero@sanigest.local", "Carla", "Rosario", "CASHIER"),
    ("compras@sanigest.local", "Pedro", "Encarnación", "PURCHASING_MANAGER"),
    ("contador@sanigest.local", "Luisa", "Beltré", "ACCOUNTANT"),
    ("lector@sanigest.local", "Víctor", "Abreu", "VIEWER"),
    ("vendedor@sanigest.local", "Nelson", "Peralta", "SELLER"),
]

# SaniGest's owner for the platform panel. Does not belong to any company. On the first login, Keycloak asks to set up
# two-step verification. In a real environment the role is granted with platform-admin.sh.
PLATFORM = "plataforma@sanigest.local"

COMPANY = {
    "name": "Suministros Faro Este",
    "legalName": "Suministros Faro Este SRL",
    "taxId": rnc(1),
    "companyType": "PERSONA_JURIDICA",
    "economicActivity": "COMERCIO",
    "email": "contacto@faroeste.sanigest.local",
    "country": "DO",
    "province": "Santo Domingo",
    "municipality": "Santo Domingo Este",
    "currency": "DOP",
    "address": "Av. San Vicente de Paúl 100",
}
# Balance of each money account at the start.
OPENING = {"BANK": "450000.00", "CASH": "15000.00", "PETTY": "8000.00", "CARD": "0.00"}
ACCOUNTS = {"BANK": "Banco Popular", "CASH": "Caja general", "PETTY": "Caja chica", "CARD": "Tarjetas por liquidar"}
SEQUENCES = {"B01": 500, "B02": 1000, "B04": 100, "E31": 2000, "E32": 5000, "E34": 500}
# What was already owed at the start: document, days from its date to the start, balance and ITBIS, and the day it is settled.
OPENING_RECEIVABLES = [
    ("hotel", "FV-0815", 20, "38940.00", "5940.00", 6),
    ("colegio", "FV-0822", 14, "17700.00", "2700.00", 11),
    ("constructora", "FV-0790", 41, "24780.00", "3780.00", None),
]
OPENING_PAYABLES = [("tecno", "TI-2291", 18, "58410.00", "8910.00", 10), ("sol", "DS-7704", 9, "21240.00", "3240.00", 17)]


def log(message: str) -> None:
    print(f"[dev-seed] {message}", flush=True)


def http(
    method: str,
    url: str,
    *,
    token: str | None = None,
    body: dict | None = None,
    form: dict | None = None,
    headers: dict | None = None,
) -> tuple[int, dict | list | None]:
    all_headers = {"Accept": "application/json", **(headers or {})}
    data = None
    if token:
        all_headers["Authorization"] = f"Bearer {token}"
    if body is not None:
        all_headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    if form is not None:
        all_headers["Content-Type"] = "application/x-www-form-urlencoded"
        data = urllib.parse.urlencode(form).encode()
    req = urllib.request.Request(url, data=data, method=method, headers=all_headers)
    try:
        with urllib.request.urlopen(req, timeout=60) as res:
            raw = res.read()
            return res.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as err:
        raw = err.read()
        try:
            return err.code, json.loads(raw) if raw else None
        except ValueError:
            return err.code, {"message": raw.decode(errors="replace")}


# --- Keycloak --------------------------------------------------------------------------------------------------------


def admin_token() -> str:
    status, data = http(
        "POST",
        f"{KEYCLOAK}/realms/master/protocol/openid-connect/token",
        form={"grant_type": "password", "client_id": "admin-cli", "username": ADMIN_USER, "password": ADMIN_PASSWORD},
    )
    if status != 200:
        sys.exit(f"Could not log in as the Keycloak administrator ({status}): {data}")
    return data["access_token"]


def ensure_keycloak() -> None:
    token = admin_token()
    base = f"{KEYCLOAK}/admin/realms/{REALM}"
    _, clients = http("GET", f"{base}/clients?clientId={CLIENT_ID}", token=token)
    if not clients:
        status, data = http(
            "POST",
            f"{base}/clients",
            token=token,
            body={
                "clientId": CLIENT_ID,
                "name": "Seeder de datos de demo (solo local)",
                "enabled": True,
                "protocol": "openid-connect",
                "publicClient": True,
                "standardFlowEnabled": False,
                "directAccessGrantsEnabled": True,
                "implicitFlowEnabled": False,
                "serviceAccountsEnabled": False,
                "defaultClientScopes": ["basic", "profile", "email", "roles"],
                "protocolMappers": [
                    {
                        "name": "sanigest-api-audience",
                        "protocol": "openid-connect",
                        "protocolMapper": "oidc-audience-mapper",
                        "config": {
                            "included.custom.audience": API_AUDIENCE,
                            "id.token.claim": "false",
                            "access.token.claim": "true",
                            "introspection.token.claim": "true",
                        },
                    }
                ],
            },
        )
        if status != 201:
            sys.exit(f"Could not create the client {CLIENT_ID} ({status}): {data}")
        log(f"Keycloak: client {CLIENT_ID} created")
    people = [(EMAIL, *OWNER.split(), "OWNER"), *TEAM, (PLATFORM, "Paula", "Medina", None)]
    for email, first, last, _ in people:
        _, users = http("GET", f"{base}/users?email={urllib.parse.quote(email)}&exact=true", token=token)
        if users:
            continue
        status, data = http(
            "POST",
            f"{base}/users",
            token=token,
            body={
                "username": email,
                "email": email,
                "firstName": first,
                "lastName": last,
                "enabled": True,
                "emailVerified": True,
                "requiredActions": ["CONFIGURE_TOTP"] if email == PLATFORM else [],
                "credentials": [{"type": "password", "value": PASSWORD, "temporary": False}],
            },
        )
        if status != 201:
            sys.exit(f"Could not create the user {email} ({status}): {data}")
        if email == PLATFORM:
            _, created = http("GET", f"{base}/users?email={urllib.parse.quote(email)}&exact=true", token=token)
            _, role = http("GET", f"{base}/roles/PLATFORM_ADMIN", token=token)
            status, data = http(
                "POST", f"{base}/users/{created[0]['id']}/role-mappings/realm", token=token, body=[role]
            )
            if status != 204:
                sys.exit(f"Could not grant the platform role to {email} ({status}): {data}")
        log(f"Keycloak: user {email} created")


class Session:
    """A user's token, renewed when it expires (lasts 15 minutes)."""

    def __init__(self, email: str = EMAIL) -> None:
        self.email = email
        self.token = ""
        self.calls = 0
        self.last_write = 0.0
        self.login()

    def login(self) -> None:
        status, data = http(
            "POST",
            f"{KEYCLOAK}/realms/{REALM}/protocol/openid-connect/token",
            form={
                "grant_type": "password",
                "client_id": CLIENT_ID,
                "username": self.email,
                "password": PASSWORD,
                "scope": "openid",
            },
        )
        if status != 200:
            sys.exit(f"Could not log in as {self.email} ({status}): {data}")
        self.token = data["access_token"]

    def call(
        self,
        method: str,
        path: str,
        body: dict | None = None,
        key: uuid.UUID | None = None,
        ok: tuple[int, ...] = (200, 201),
    ):
        headers = {"Idempotency-Key": str(key)} if key else None
        relogged = False
        for attempt in range(40):
            if method != "GET":
                # The gateway limits writes per user (GATEWAY_RATE_LIMIT_WRITES, 60/min by default).
                wait = self.last_write + WRITE_INTERVAL - time.monotonic()
                if wait > 0:
                    time.sleep(wait)
                self.last_write = time.monotonic()
            self.calls += 1
            status, data = http(method, API + path, token=self.token, body=body, headers=headers)
            if status == 401 and not relogged:
                relogged = True
                self.login()
                continue
            if status == 429:
                time.sleep(10)
                continue
            if status in (502, 503, 504) and attempt < 5:
                time.sleep(2 * (attempt + 1))
                continue
            if status not in ok:
                raise RuntimeError(f"{method} {path} -> {status}: {data}")
            return (data or {}).get("data") if isinstance(data, dict) else data
        raise RuntimeError(f"{method} {path}: no valid response")

    def all(self, path: str) -> list[dict]:
        items, page = [], 0
        while True:
            data = self.call("GET", f"{path}{'&' if '?' in path else '?'}page={page}&size=100")
            items += data["items"]
            page += 1
            if page >= data["totalPages"]:
                return items


# --- Company, team and settings --------------------------------------------------------------------------------------


def ensure_company(api: Session) -> int:
    api.call("POST", "/users/me/bootstrap")
    companies = api.call("GET", "/users/me/companies") or []
    mine = next((c for c in companies if c.get("companyName") == COMPANY["name"]), None)
    if mine:
        return int(mine["companyId"])
    created = api.call("POST", "/companies", COMPANY)
    log(f"Company '{COMPANY['name']}' created (id {created['id']})")
    return int(created["id"])


def ensure_subscription(api: Session, company: int) -> None:
    """Pays for the Pro plan with the simulated card: the demo company must not end up read-only."""
    base = f"/companies/{company}/subscription"
    current = api.call("GET", base)
    if not current["paymentsAvailable"] or current["status"] == "ACTIVE":
        return
    checkout = api.call("POST", f"{base}/checkouts", {"plan": "PRO"})
    if checkout["provider"] != "SIMULATED":
        return
    api.call("POST", f"{base}/checkouts/{checkout['checkoutId']}/confirm", {"result": "APPROVED"})
    log("Pro subscription paid with the simulated card")


def page_items(data) -> list[dict]:
    return data.get("items", []) if isinstance(data, dict) else (data or [])


def ensure_team(owner: Session, company: int) -> None:
    """Each team user: profile, invitation from the owner (generates the email in Mailpit) and acceptance."""
    members = {(m.get("email") or "").lower() for m in owner.all(f"/companies/{company}/members")}
    for email, _, _, role in TEAM:
        if email in members:
            continue
        member = Session(email)
        member.call("POST", "/users/me/bootstrap")
        owner.call("POST", f"/companies/{company}/invitations", {"email": email, "role": role}, ok=(201, 409))
        pending = [i for i in page_items(member.call("GET", "/users/me/invitations")) if int(i["companyId"]) == company]
        if not pending:
            raise RuntimeError(f"{email} has no pending invitation from company {company}")
        member.call("POST", f"/invitations/{pending[0]['invitationId']}/accept", {})
        log(f"  + {email} ({role})")


def save_settings(api: Session, base: str, **sections: dict) -> None:
    current = api.call("GET", f"{base}/settings")
    body = {k: v for k, v in current.items() if k not in ("companyId", "updatedAt", "updatedBy")}
    api.call("PUT", f"{base}/settings", {**body, **{k: {**body[k], **v} for k, v in sections.items()}})


def start_of(api: Session, base: str, today: date) -> date | None:
    """First day of the history: the date of the bank's opening balance. ``None`` if the company comes from an earlier seed."""
    day = today.isoformat()
    for account in api.call("GET", f"{base}/money-accounts/balances?from={day}&to={day}"):
        if account["name"] == ACCOUNTS["BANK"] and account["startingDate"]:
            return date.fromisoformat(account["startingDate"])
    if api.call("GET", f"{base}/invoices?size=1")["totalElements"]:
        return None
    save_settings(
        api,
        base,
        fiscal={"invoicingMode": "TRADITIONAL"},
        documents={"invoiceFooter": "Gracias por su compra. Cambios dentro de los 15 días con su factura."},
    )
    return add_months(today, -MONTHS_BACK)


def ensure(api: Session, path: str, name_field: str, wanted: dict[str, dict]) -> dict[str, dict]:
    existing = {row[name_field].lower(): row for row in api.all(path)}
    out = {}
    for key, body in wanted.items():
        row = existing.get(body[name_field].lower())
        if row is None:
            row = api.call("POST", path, body)
            log(f"  + {body[name_field]}")
        out[key] = row
    return out


def product_bodies(items: dict[str, Item], suppliers: dict[str, dict], first: int = 1) -> dict[str, dict]:
    bodies = {}
    for n, (key, item) in enumerate(items.items(), start=first):
        goods = item.type == "PRODUCT"
        bodies[key] = {
            "type": item.type,
            "name": item.name,
            "category": item.category,
            "unit": item.unit,
            "cost": str(item.cost),
            "price": str(item.price),
            "taxRate": f"{item.rate}.00",
            "taxExempt": item.rate == 0,
            "trackInventory": goods,
            "status": "ACTIVE",
            "availableForSale": True,
            "availableForPurchase": goods,
        }
        if goods:
            bodies[key] |= {
                "initialStock": str(item.stock),
                "minStock": str(item.minimum),
                "maxStock": str(item.stock * 2),
                "location": item.location,
                "barcode": f"746000{n:06d}",
                "mainSupplierId": suppliers[item.supplier]["id"],
            }
    return bodies


def ensure_accounts(api: Session, base: str, start: date) -> dict[str, str]:
    """Id of each money account, with its opening balance. The first query creates the cash accounts; the seed adds the bank."""
    path = f"{base}/money-accounts"
    ids = {a["name"]: a["id"] for a in api.call("GET", path)}
    if ACCOUNTS["BANK"] not in ids:
        ids[ACCOUNTS["BANK"]] = api.call("POST", path, {"name": ACCOUNTS["BANK"], "type": "BANK"})["id"]
        for key, amount in OPENING.items():
            api.call("PUT", f"{path}/{ids[ACCOUNTS[key]]}/starting-balance", {"amount": amount, "date": start.isoformat()})
    return {key: ids[name] for key, name in ACCOUNTS.items()}


def ensure_sequences(api: Session, base: str, start: date) -> None:
    path = f"{base}/fiscal-sequences"
    current = {s["series"]: s["rangeEnd"] for s in api.call("GET", path)["sequences"]}
    for series, last in SEQUENCES.items():
        if not current.get(series):
            api.call("PUT", f"{path}/{series}", {"from": 1, "to": last, "expiresOn": f"{start.year + 1}-12-31"})


# --- Recording the plan ----------------------------------------------------------------------------------------------


class Recorder:
    """Records through the API what the plan says, with the user responsible for each thing."""

    def __init__(self, owner: Session, base: str, business: Business, accounts, customers, suppliers, products) -> None:
        self.owner = owner
        self.admin, self.biller, self.cashier, self.buyer, self.accountant = (Session(TEAM[n][0]) for n in range(5))
        self.base = base
        self.business = business
        self.accounts = accounts
        self.customers = {k: v["id"] for k, v in customers.items()}
        self.suppliers = {k: v["id"] for k, v in suppliers.items()}
        self.products = {k: v["id"] for k, v in products.items()}
        self.ids: dict[uuid.UUID, str | None] = {}
        self.count: dict[str, int] = {}
        self.electronic = False

    def note(self, what: str) -> None:
        self.count[what] = self.count.get(what, 0) + 1

    def paid(self, method: str | None, day: date, days: int, key: uuid.UUID, account: str = "BANK") -> dict:
        if method is None:
            return {"paymentCondition": "CREDIT", "dueDate": (day + timedelta(days=days)).isoformat()}
        account = {"CASH": "PETTY" if account == "PETTY" else "CASH", "CARD": "CARD"}.get(method, "BANK")
        reference = {} if method == "CASH" else {"paymentReference": reference_of(key)}
        return {"paymentCondition": "CASH", "paymentMethod": method, "paymentAccount": self.accounts[account], **reference}

    def day(self, plan) -> None:
        if plan.date >= self.business.electronic_from and not self.electronic:
            if self.owner.call("GET", f"{self.base}/settings")["fiscal"]["invoicingMode"] != "ELECTRONIC":
                save_settings(self.owner, self.base, fiscal={"invoicingMode": "ELECTRONIC"})
                log(f"From {plan.date} on, invoices are issued with e-CF (simulated DGII)")
            self.electronic = True
        for purchase in plan.purchases:
            self.purchase(purchase)
        for returned in plan.returns:
            self.supplier_return(returned)
        for sale in plan.sales:
            self.sale(sale)
        for settlement in plan.collections:
            self.collect(settlement, plan.date)
        for settlement in plan.payments:
            self.pay(settlement, plan.date)
        self.openings(plan.date)
        for movement in plan.movements:
            self.movement(movement, plan.date)
        if plan.itbis_month:
            self.pay_itbis(plan.itbis_month, plan.date)

    def sale(self, sale: Sale) -> str | None:
        """Id of the invoice. Repeating it returns the one already issued; ``None`` if there is no stock left."""
        if sale.key in self.ids:
            return self.ids[sale.key]
        body = {
            "customerId": self.customers[sale.customer],
            "receiptType": "CREDITO_FISCAL" if sale.tax_credit else "CONSUMIDOR_FINAL",
            "issueDate": sale.day.isoformat(),
            **self.paid(sale.method, sale.day, 30, sale.key),
            "status": "ISSUED",
            "lines": [self.line(line) for line in sale.lines],
        }
        seller = self.admin if sale.key.int % 3 == 0 else self.biller
        try:
            self.ids[sale.key] = seller.call("POST", f"{self.base}/invoices", body, sale.key)["id"]
            self.note("invoices")
        except RuntimeError as err:
            if "Not enough stock" not in str(err):
                raise
            log(f"No stock for a sale on {sale.day}: skipped")
            self.ids[sale.key] = None
        return self.ids[sale.key]

    def line(self, line: Line) -> dict:
        item = ITEMS[line.item]
        return {"productId": self.products[line.item], "quantity": str(line.quantity), "unitPrice": str(item.price),
                "discountPercent": f"{line.discount}.00", "itbisRate": f"{item.rate}.00", "itbisExempt": item.rate == 0}  # fmt: skip

    def purchase(self, p: Purchase) -> str:
        if p.key in self.ids:
            return self.ids[p.key]
        body = {
            "type": p.type,
            "supplierId": self.suppliers[p.supplier],
            "documentDate": p.day.isoformat(),
            "receiptType": "CREDITO_FISCAL",
            "ncf": p.ncf,
            **self.paid(p.method, p.day, 30, p.key, p.account),
            "status": "REGISTERED",
        }
        if p.withholding:
            body["withholding"] = p.withholding
        if p.type == "PURCHASE":
            body |= {"receptionStatus": "COMPLETE", "warehouse": "Almacén general", "lines": [self.cost_line(n, q) for n, q in p.items]}
        elif p.type == "ASSET":
            line = {"description": p.concept, "quantity": str(p.quantity), "unitCost": str(money(p.amount)), "itbisRate": f"{p.rate}.00"}
            body |= {"assetCategory": p.category, "lines": [line]}
        else:
            body["expense"] = {"category": p.category, "concept": p.concept, "amount": str(money(p.amount)), "itbisRate": f"{p.rate}.00"}
            if p.supplier == "combustible":
                body["servicesAmount"] = "0.00"
        taxes = {}
        if p.shared:
            taxes["itbisProportional"] = str(money(p.amount * p.rate / 100))
        if p.telecom:
            taxes |= {"selectiveTax": str(money(p.amount * 10 / 100)), "otherTaxes": str(money(p.amount * 2 / 100))}
        if taxes:
            body["taxes"] = taxes
        user = self.accountant if p.type == "EXPENSE" else self.buyer
        self.ids[p.key] = user.call("POST", f"{self.base}/purchases", body, p.key)["id"]
        self.note("purchases and expenses")
        return self.ids[p.key]

    def cost_line(self, name: str, quantity: int) -> dict:
        item = ITEMS[name]
        return {"productId": self.products[name], "quantity": str(quantity), "unitCost": str(item.cost), "itbisRate": f"{item.rate}.00"}

    def supplier_return(self, r: SupplierReturn) -> None:
        path = f"{self.base}/purchases/{self.purchase(r.purchase)}/supplier-notes"
        net = ITEMS[r.item].cost * r.quantity
        body = {
            "kind": "CREDIT",
            "ncf": r.ncf,
            "noteDate": r.purchase.day.isoformat(),
            "reason": "Paquetes recibidos con humedad",
            "goodsAmount": str(money(net)),
            "servicesAmount": "0.00",
            "itbis": str(money(net * ITEMS[r.item].rate / 100)),
            "returned": [{"productId": self.products[r.item], "quantity": str(r.quantity)}],
            "purchaseVersion": self.buyer.call("GET", path)["purchaseVersion"],
        }
        self.buyer.call("POST", path, body, r.key)
        self.note("supplier notes")

    def collect(self, s: Settlement, day: date) -> None:
        invoice = self.sale(s.document)
        if invoice:
            self.settle(self.cashier, "receivables", "invoices", "invoiceVersion", invoice, s, day)

    def pay(self, s: Settlement, day: date) -> None:
        self.settle(self.accountant, "payables", "purchases", "purchaseVersion", self.purchase(s.document), s, day)

    def settle(self, user: Session, kind: str, path: str, version: str, doc: str, s: Settlement, day: date) -> None:
        detail = user.call("GET", f"{self.base}/{kind}/{doc}")
        balance = Decimal(detail["balance"])
        amount = min(balance, s.part or balance)
        if not amount or any(p["paymentDate"] == day.isoformat() for p in detail["payments"]):
            return
        body = {
            "amount": str(amount),
            "paymentDate": day.isoformat(),
            "method": s.method,
            "account": self.accounts["CASH" if s.method == "CASH" else "BANK"],
            **({} if s.method == "CASH" else {"reference": reference_of(s.key)}),
            version: detail[version],
        }
        if s.itbis_withheld:
            body["itbisWithheld"] = str(s.itbis_withheld)
        user.call("POST", f"{self.base}/{path}/{doc}/payments", body, s.key)
        self.note("collections" if kind == "receivables" else "payments")

    def openings(self, day: date) -> None:
        for kind, rows, user, path, version, field in (
            ("receivables", OPENING_RECEIVABLES, self.cashier, "invoices", "invoiceVersion", "invoice"),
            ("payables", OPENING_PAYABLES, self.accountant, "purchases", "purchaseVersion", "purchase"),
        ):
            for _, number, _, _, _, paid_on in rows:
                if paid_on != (day - self.business.start).days:
                    continue
                found = [r for r in user.all(f"{self.base}/{kind}?search={number}") if r[f"{field}Number"] == number]
                if found:
                    settlement = Settlement(self.business.key("opening", number), None, "TRANSFER")
                    self.settle(user, kind, path, version, found[0][f"{field}Id"], settlement, day)

    def import_openings(self) -> None:
        start = self.business.start
        for kind, rows, prefix, dated, extra in (
            ("receivables", OPENING_RECEIVABLES, "customer", "issueDate", {}),
            ("payables", OPENING_PAYABLES, "supplier", "documentDate", {"type": "PURCHASE"}),
        ):
            people = CUSTOMERS if kind == "receivables" else SUPPLIERS
            body = [
                {
                    f"{prefix}TaxId": people[who]["taxId"],
                    "number": number,
                    dated: (start - timedelta(days=age)).isoformat(),
                    "dueDate": (start + timedelta(days=30 - age)).isoformat(),
                    "balance": balance,
                    "itbis": itbis,
                    **extra,
                }
                for who, number, age, balance, itbis, _ in rows
            ]
            self.accountant.call("POST", f"{self.base}/{kind}/opening-balances/import", {"validateOnly": False, "rows": body})

    def movement(self, m: Movement, day: date) -> None:
        body = {"type": m.type, "date": day.isoformat(), "concept": m.concept, "account": self.accounts[m.account], "amount": str(m.amount),
                "reference": reference_of(m.key)}  # fmt: skip
        if m.type == "INTERNAL_TRANSFER":
            body["destinationAccount"] = self.accounts[m.destination]
        else:
            body |= {"category": m.category, "method": "TRANSFER", "party": m.party}
        self.accountant.call("POST", f"{self.base}/movements", body, m.key)
        self.note("movements")

    def pay_itbis(self, month: date, day: date) -> None:
        """Files the month: saves the IT-1 draft and pays its total, as the screen calculates it."""
        query = f"month={month:%Y-%m}"
        sales = self.accountant.call("GET", f"{self.base}/reports/it1/sales?{query}")
        purchases = self.accountant.call("GET", f"{self.base}/reports/it1/purchases?{query}")
        credit = Decimal(sales["carriedCredit"] or 0)
        due = itbis_due(sales, purchases) - credit
        withheld = sum((Decimal(v) for v in purchases["withheld"].values()), Decimal(0))
        zero = ("importItbis", "importItbisProportional", "adjustmentAmount", "cardWithheld", "stateWithheld", "compensable",
                "paymentsOnAccount", "compensations", "withholdingPaymentsOnAccount")  # fmt: skip
        draft = dict.fromkeys(zero, "0.00") | {"adjustmentCount": 0, "previousCredit": str(credit), "newCredit": str(max(-due, money(0)))}
        self.accountant.call("PUT", f"{self.base}/reports/it1/draft?{query}", draft)
        total = max(due, Decimal(0)) + withheld
        concept = f"IT-1 de {month:%m/%Y}: ITBIS"
        if total:
            self.movement(Movement(self.business.key("it1", month), "EXPENSE", concept, total, "BANK", "TAX_PAYMENT", party="DGII"), day)


def reference_of(key: uuid.UUID) -> str:
    """Stable bank reference, nine digits long."""
    return f"{key.int % 10**9:09d}"


def itbis_due(sales: dict, purchases: dict) -> Decimal:
    """IT-1 boxes 26, 27 and 33, without what is entered by hand. Negative: credit balance."""

    def number(value) -> Decimal:
        return Decimal(value)

    operations = (number(sales["fiscalCredit"]["amount"]) + number(sales["consumer"]["amount"])
                  - number(sales["creditNotes"]["amount"]) + number(sales["lateCreditNotes"]["amount"]))  # fmt: skip
    taxed = operations - number(sales["exempt"])
    rates = ((sales["taxed18"], 18), (sales["taxed16"], 16), (sales["assetSales"], 18))
    charged = sum((money(number(base) * rate / 100) for base, rate in rates), Decimal(0))
    shared = purchases["proportional"]
    deductible = sum((number(v) for v in purchases["deductible"].values()), Decimal(0))
    deductible += sum((money(number(v) * taxed / operations) for v in shared.values()), Decimal(0)) if operations else 0
    return charged - deductible - number(sales["itbisWithheld"])


# --- What carries today's date ---------------------------------------------------------------------------------------


def cash_shift(rec: Recorder, upcoming: list, today: date) -> str | None:
    """One cash register shift for the day (they cannot be backdated): collects two invoices that were about to be paid and closes balanced."""
    iso, base, cashier = today.isoformat(), rec.base, rec.cashier
    if page_items(cashier.call("GET", f"{base}/cash-sessions?from={iso}&to={iso}&size=1")):
        return None
    session = cashier.call("POST", f"{base}/cash-sessions", {"openingFloat": "2000.00", "durationHours": 8}, rec.business.key("shift", iso))
    version, collected = session["version"], 0
    for s in upcoming:
        if collected == 2:
            break
        if s.document.day > today or s.itbis_withheld or s.part:
            continue
        invoice = rec.sale(s.document)
        detail = cashier.call("GET", f"{base}/receivables/{invoice}") if invoice else {"balance": "0"}
        if not Decimal(detail["balance"]):
            continue
        cash = s.method == "CASH"
        tender = {"method": "CASH" if cash else "TRANSFER", "account": rec.accounts["CASH" if cash else "BANK"], "amount": detail["balance"]}
        result = cashier.call(
            "POST",
            f"{base}/cash-sessions/{session['id']}/collections",
            {
                "invoiceId": invoice,
                "invoiceVersion": detail["invoiceVersion"],
                "sessionVersion": version,
                "tenders": [tender if cash else {**tender, "reference": reference_of(s.key)}],
            },
            rec.business.key("shift", iso, invoice),
        )
        version, collected = result["session"]["version"], collected + 1
    current = cashier.call("GET", f"{base}/cash-sessions/{session['id']}")
    cashier.call(
        "POST",
        f"{base}/cash-sessions/{session['id']}/close",
        {"countedCash": current["totals"]["expectedCash"], "notes": None, "version": current["version"]},
        rec.business.key("shift-close", iso),
    )
    return f"{session['number']} with {collected} collections"


def ensure_branch(rec: Recorder) -> None:
    """The second warehouse and what was counted in it. That of the main one is not touched: the plan of each day counts on it."""
    base, buyer = rec.base, rec.buyer
    warehouses = buyer.call("GET", f"{base}/warehouses")
    branch = next((w for w in warehouses if w["code"] == BRANCH["code"]), None) or buyer.call("POST", f"{base}/warehouses", BRANCH)
    if buyer.all(f"{base}/inventory/levels?warehouseId={branch['id']}"):
        return
    lines = [{"productId": rec.products[name], "expectedStock": "0", "countedStock": str(units)} for name, units in BRANCH_STOCK.items()]
    body = {"warehouseId": branch["id"], "reason": "COUNT", "notes": "Conteo inicial de la sucursal", "lines": lines}
    buyer.call("POST", f"{base}/products/stock-adjustments", body, rec.business.key("branch", branch["id"]))
    log(f"{BRANCH['name']}: {len(lines)} products")


def ensure_transfers(rec: Recorder) -> None:
    """One received and one on the way. Each step is only done if it is missing."""
    base, buyer = f"{rec.base}/inventory/transfers", rec.buyer
    warehouses = buyer.call("GET", f"{rec.base}/warehouses")
    branch = next(w["id"] for w in warehouses if w["code"] == BRANCH["code"])
    main = next(w["id"] for w in warehouses if w["isDefault"])
    if branch == main:
        return
    for name, units, arrived in TRANSFERS:
        lines = [{"productId": rec.products[name], "quantity": str(units)}]
        draft = {"fromWarehouseId": branch, "toWarehouseId": main, "notes": "Reposición del almacén principal", "lines": lines}
        transfer = buyer.call("POST", base, draft, rec.business.key("transfer", name))
        if transfer["status"] == "DRAFT":
            transfer = buyer.call("POST", f"{base}/{transfer['id']}/send", {"version": transfer["version"]},
                                  rec.business.key("transfer-send", name))  # fmt: skip
        if arrived and transfer["status"] == "IN_TRANSIT":
            transfer = buyer.call("POST", f"{base}/{transfer['id']}/receive", {"version": transfer["version"], "lines": lines},
                                  rec.business.key("transfer-receive", name))  # fmt: skip
        log(f"Transfer {transfer['number']}: {transfer['status']}")


def ensure_lots(rec: Recorder, suppliers: dict[str, dict], today: date) -> None:
    """Products controlled by lot, with what was counted of each one. Only once: the dates are those of the first time."""
    bodies = product_bodies(LOT_ITEMS, suppliers, first=len(ITEMS) + 1)
    for name, body in bodies.items():
        body |= {"tracking": "LOT", "maxStock": str(2 * sum(units for _, _, units in LOTS[name]))}
    products = ensure(rec.buyer, f"{rec.base}/products", "name", bodies)
    for name, product in products.items():
        if rec.buyer.all(f"{rec.base}/inventory/lots?productId={product['id']}"):
            continue
        lines = [{"productId": product["id"], "lot": lot, "expiresOn": str(today + timedelta(days=days)), "expectedStock": "0", "countedStock": str(units)}
                 for lot, days, units in LOTS[name]]  # fmt: skip
        body = {"reason": "COUNT", "notes": "Conteo inicial de los lotes", "lines": lines}
        rec.buyer.call("POST", f"{rec.base}/products/stock-adjustments", body, rec.business.key("lots", name, today))
        log(f"{product['name']}: {len(lines)} lots")


def ensure_revaluation(rec: Recorder) -> None:
    """One change of the unit cost. The key makes a second run return the one already recorded."""
    name, cost, reason = REVALUATION
    body = {"productId": rec.products[name], "unitCost": cost, "reason": reason}
    done = rec.buyer.call("POST", f"{rec.base}/inventory/revaluations", body, rec.business.key("revaluation", name))
    log(f"Revaluation {done['number']}")


def extras(rec: Recorder, plans: list, today: date) -> None:
    """Once: what can only be dated today, so that no module is left empty. The quotes go last and mark that it finished."""
    base, key = rec.base, rec.business.key
    if rec.biller.call("GET", f"{base}/quotes?size=1")["totalElements"]:
        return
    credit_note(rec, plans, today)
    drafts_and_received(rec, today)
    for month in (add_months(today, n) for n in range(-MONTHS_BACK, 0)):
        reconcile(rec, month)
    last_closed = add_months(today, -2)
    if last_closed >= rec.business.start:
        rec.accountant.call("POST", f"{base}/month-closing/close", {"month": f"{last_closed:%Y-%m}"}, ok=(200, 201, 409))
    # Everything filed except the previous month: it is what the accountant still has pending.
    for month in (add_months(today, n) for n in range(-MONTHS_BACK, -1)):
        due = add_months(month, 1)
        for form, day in (("606", 12), ("607", 12), ("608", 13), ("IT1", 18)):
            filing = {"month": f"{month:%Y-%m}", "form": form, "filedOn": due.replace(day=day).isoformat()}
            rec.accountant.call("POST", f"{base}/tax-filings/mark", filing, ok=(200, 201, 409))
    overdue = [r for r in rec.accountant.all(f"{base}/receivables?status=OVERDUE") if r["customerName"].startswith("Constructora")]
    if overdue:
        rec.accountant.call("POST", f"{base}/receivables/{overdue[0]['invoiceId']}/reminders", {"includeOverdue": True}, ok=(200, 400))
    voids = {"from": SEQUENCES["B01"] - 9, "to": SEQUENCES["B01"], "reason": "Talonario con errores de impresión", "dgiiType": "02"}
    rec.owner.call("POST", f"{base}/fiscal-sequences/B01/voids", voids, ok=(200, 201, 400))

    def recurring(name: str, customer: str, next_date: date, item: Line, notes: str) -> dict:
        body = {"customerId": rec.customers[customer], "frequency": "MONTHLY", "nextDate": next_date.isoformat(), "creditDays": 30,
                "notes": notes, "lines": [rec.line(item)]}  # fmt: skip
        return rec.biller.call("POST", f"{base}/recurring-invoices", body, key("recurring", name))

    recurring("clinica", "clinica", today, Line("mantenimiento", 2), "Iguala de mantenimiento de equipos")
    recurring("hotel", "hotel", add_months(today, 1), Line("consultoria", 4), "Consultoría mensual de sistemas")
    paused = recurring("colegio", "colegio", add_months(today, 1), Line("mantenimiento", 1), "Mantenimiento del laboratorio")
    if paused["status"] == "ACTIVE":
        rec.biller.call("PUT", f"{base}/recurring-invoices/{paused['id']}/status", {"status": "PAUSED", "version": paused["version"]})

    def quote(name: str, customer: str, days: int, lines: list[Line], notes: str) -> dict:
        body = {"customerId": rec.customers[customer], "validUntil": (today + timedelta(days=days)).isoformat(), "notes": notes,
                "lines": [rec.line(line) for line in lines]}  # fmt: skip
        return rec.biller.call("POST", f"{base}/quotes", body, key("quote", name))

    accepted = quote("colegio", "colegio", 15, [Line("resma", 10), Line("folder", 5)], "Material para el segundo semestre")
    if accepted["status"] == "OPEN":
        rec.biller.call("POST", f"{base}/quotes/{accepted['id']}/invoice", {"version": accepted["version"]})
    rejected = quote("constructora", "constructora", 7, [Line("silla", 4)], "Mobiliario de la oficina de obra")
    if rejected["status"] == "OPEN":
        rec.biller.call("PUT", f"{base}/quotes/{rejected['id']}/status", {"status": "REJECTED", "version": rejected["version"]})
    quote("maria", "maria", 15, [Line("toner", 1), Line("resma", 3)], "Precio válido por 15 días")
    quote("hotel", "hotel", 30, [Line("desinfectante", 30, 5), Line("cafe", 40, 5)], "Suministro de enero, con 5 % por volumen")


def credit_note(rec: Recorder, plans: list, today: date) -> None:
    """The customer returns part of a recent sale on credit that has not been collected."""
    recent = [s for p in reversed(plans) for s in p.sales if (today - s.day).days >= 2 and s.method is None and s.lines[0].item in ("resma", "toner", "folder")]
    for sale in recent[:5]:
        invoice = rec.sale(sale)
        for _ in range(20):
            detail = rec.admin.call("GET", f"{rec.base}/invoices/{invoice}")
            if not detail["electronic"] or detail["electronic"]["status"].startswith("ACCEPTED"):
                break
            time.sleep(3)
        if detail["paymentStatus"] != "PENDING":
            continue
        body = {"invoiceVersion": detail["version"], "reason": "Llegaron unidades con el empaque dañado", "restock": True,
                "lines": [{"line": 0, "quantity": "1"}]}  # fmt: skip
        rec.admin.call("POST", f"{rec.base}/invoices/{invoice}/credit-notes", body, rec.business.key("credit-note"))
        return


def drafts_and_received(rec: Recorder, today: date) -> None:
    """One draft purchase, another half received and the inbox of suppliers' e-CFs."""
    base, key, iso = rec.base, rec.business.key, today.isoformat()

    def order(name: str, supplier: str, items: list[tuple[str, int]], status: str, order: int) -> dict:
        body = {"type": "PURCHASE", "supplierId": rec.suppliers[supplier], "documentDate": iso, "receiptType": "CREDITO_FISCAL",
                "ncf": rec.business.ncf(supplier, today, order), "paymentCondition": "CREDIT", "dueDate": (today + timedelta(days=30)).isoformat(),
                "status": status, "receptionStatus": "PENDING", "lines": [rec.cost_line(n, q) for n, q in items]}  # fmt: skip
        return rec.buyer.call("POST", f"{base}/purchases", body, key("order", name))

    order("draft", "muebles", [("silla", 6)], "DRAFT", 7)
    partial = order("partial", "tecno", [("toner", 20), ("hdmi", 30)], "REGISTERED", 8)
    if partial["receptionStatus"] == "PENDING":
        body = {"receptionDate": iso, "notes": "Faltan cables: llegan en el próximo envío", "purchaseVersion": partial["version"],
                "lines": [{"productId": rec.products["toner"], "quantity": "20"}, {"productId": rec.products["hdmi"], "quantity": "10"}]}  # fmt: skip
        rec.buyer.call("POST", f"{base}/purchases/{partial['id']}/receptions", body, key("reception"))

    inbox = f"{base}/received-invoices"
    if rec.buyer.call("GET", f"{inbox}?size=1")["totalElements"] or not rec.buyer.call("GET", f"{inbox}?size=1")["simulated"]:
        return
    approved, rejected = (rec.buyer.call("POST", f"{inbox}/simulation", {"supplierId": rec.suppliers["sol"]}) for _ in range(2))
    rec.buyer.call("POST", f"{inbox}/simulation", {"supplierId": rec.suppliers["tecno"]})
    rec.buyer.call("POST", f"{inbox}/simulation", {"supplierId": rec.suppliers["telefono"], "kind": "TELECOM"})
    rec.buyer.call("POST", f"{inbox}/{approved['id']}/response", {"decision": "APPROVED"})
    reason = "No pedimos esta mercancía: la factura está repetida"
    rec.buyer.call("POST", f"{inbox}/{rejected['id']}/response", {"decision": "REJECTED", "reason": reason})


def reconcile(rec: Recorder, month: date) -> None:
    """Imports the bank statement and reconciles it. Some items from the last month are left to review."""
    user, open_month = rec.accountant, add_months(month, 1) == add_months(date.today(), 0)
    base = f"{rec.base}/money-accounts/{rec.accounts['BANK']}/reconciliation"
    period = f"from={month}&to={add_months(month, 1) - timedelta(days=1)}"
    if user.call("GET", f"{base}?{period}&size=1")["totalElements"]:
        return
    movements = sorted(user.all(f"{base}/movements?{period}"), key=lambda m: (m["date"], m["number"]))
    if open_month:
        movements = movements[:-2]  # Not yet in the bank.
    groups: dict[str, list[dict]] = {}
    for m in movements:  # The bank settles the cards in one line, already net of its commission.
        cards = "tarjeta" in m["concept"]
        groups.setdefault(f"cards:{m['date']}" if cards else m["id"], []).append(m)
    rows, seen = [], {}
    for group in groups.values():
        amount = sum((Decimal(m["amount"]) for m in group), Decimal(0))
        who = (group[0]["party"] or group[0]["concept"]).upper()
        row = {"date": group[0]["date"], "description": f"{'CR' if amount > 0 else 'DB'} {who}"[:120],
               "reference": group[0]["reference"] or "", "amount": str(amount)}  # fmt: skip
        same = tuple(row.values())
        seen[same] = seen.get(same, 0) + 1
        rows.append({**row, "occurrence": seen[same]})
    if open_month:
        rows.append({"date": rows[-1]["date"], "description": "DB IMPUESTO 0.15% LEY 288-04", "reference": "", "amount": "-412.35", "occurrence": 1})
    for n in range(0, len(rows), 100):
        user.call("POST", f"{base}/statement-lines/import", {"rows": rows[n : n + 100], "validateOnly": False})
    if not open_month:
        by_reference = {(g[0]["date"], g[0]["reference"]): [m["id"] for m in g] for g in groups.values()}
        user.call("POST", f"{base}/suggestions", {"from": str(month), "to": str(add_months(month, 1) - timedelta(days=1))})
        for line in user.all(f"{base}?{period}&status=PENDING"):
            ids = by_reference.get((line["date"], line["reference"]))
            if ids:
                user.call("PUT", f"{base}/statement-lines/{line['id']}/movements", {"movementIds": ids})
    log(f"Bank for {month:%m/%Y}: {len(rows)} lines imported")


def main() -> None:
    if os.environ.get("DEV_SEED_ENABLED", "true").lower() == "false":
        log("disabled (DEV_SEED_ENABLED=false)")
        return
    started, today = time.monotonic(), date.today()
    ensure_keycloak()
    owner = Session()
    company = ensure_company(owner)
    base = f"/companies/{company}"
    ensure_subscription(owner, company)
    start = start_of(owner, base, today)
    if start is None:
        log(f"Company {company} comes from an earlier version of this data: left untouched.")
        return
    log("Team, customers, suppliers and items:")
    if HISTORY:
        ensure_team(owner, company)
    customers = ensure(owner, f"{base}/customers", "fullName", CUSTOMERS)
    suppliers = ensure(owner, f"{base}/suppliers", "name", SUPPLIERS)
    products = ensure(owner, f"{base}/products", "name", product_bodies(ITEMS, suppliers))
    accounts = ensure_accounts(owner, base, start)
    ensure_sequences(owner, base, start)
    if not HISTORY:
        log(f"Done in {time.monotonic() - started:.0f}s, without history. User (password DEV_SEED_PASSWORD): {EMAIL}")
        return

    rec = Recorder(owner, base, Business(company, start), accounts, customers, suppliers, products)
    latest = owner.call("GET", f"{base}/invoices?size=1&sort=-issueDate")["items"]
    first = date.fromisoformat(latest[0]["issueDate"]) if latest else start
    if not latest:
        rec.import_openings()
    plans = rec.business.days(today + timedelta(days=10))
    log(f"Company {company}: from {first} to {today}...")
    for plan in plans:
        if first <= plan.date <= today:
            rec.day(plan)
            if plan.date.day == 1:
                log(f"  {plan.date:%m/%Y}...")
    log("Recorded: " + ", ".join(f"{n} {what}" for what, n in rec.count.items()))
    shift = cash_shift(rec, [s for p in plans if p.date > today for s in p.collections], today)
    log(f"Cash register: {'shift ' + shift if shift else 'already opened today'}")
    ensure_branch(rec)
    ensure_transfers(rec)
    ensure_lots(rec, suppliers, today)
    ensure_revaluation(rec)
    extras(rec, [p for p in plans if p.date <= today], today)
    log(
        f"Done in {time.monotonic() - started:.0f}s. Users (password DEV_SEED_PASSWORD): {EMAIL} (OWNER), "
        + ", ".join(f"{email} ({role})" for email, _, _, role in TEAM)
    )


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as err:
        sys.exit(f"[dev-seed] ERROR: {err}")
