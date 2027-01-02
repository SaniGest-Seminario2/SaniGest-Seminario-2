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
    CLASSIFICATION,
    CUSTOMERS,
    ITEMS,
    LOT_ITEMS,
    LOTS,
    OWNER,
    PRICE_LISTS,
    REVALUATION,
    SERIAL_ITEMS,
    SERIALS,
    SERIALS_CUSTOMER,
    SERIALS_SOLD,
    SUPPLIERS,
    TRANSFERS,
    VARIANT_ATTRIBUTES,
    VARIANT_ITEMS,
    VARIANT_STOCK,
    WARRANTY_MONTHS,
    Business,
    Item,
    Line,
    Movement,
    Purchase,
    Sale,
    Settlement,
    SupplierReturn,
    add_months,
    round_money,
    make_rnc,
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
    "taxId": make_rnc(1),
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
# Name of the bank the seed adds and codes of the accounts the system creates, which have no name until the company writes one.
ACCOUNTS = {"BANK": "Banco Popular", "CASH": "GENERAL_CASH", "PETTY": "PETTY_CASH", "CARD": "CARDS_RECEIVABLE"}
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


def send_request(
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
    request = urllib.request.Request(url, data=data, method=method, headers=all_headers)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as error:
        raw = error.read()
        try:
            return error.code, json.loads(raw) if raw else None
        except ValueError:
            return error.code, {"message": raw.decode(errors="replace")}


# --- Keycloak --------------------------------------------------------------------------------------------------------


def admin_token() -> str:
    status, data = send_request(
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
    _, clients = send_request("GET", f"{base}/clients?clientId={CLIENT_ID}", token=token)
    if not clients:
        status, data = send_request(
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
        _, users = send_request("GET", f"{base}/users?email={urllib.parse.quote(email)}&exact=true", token=token)
        if users:
            continue
        status, data = send_request(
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
            _, created = send_request("GET", f"{base}/users?email={urllib.parse.quote(email)}&exact=true", token=token)
            _, role = send_request("GET", f"{base}/roles/PLATFORM_ADMIN", token=token)
            status, data = send_request(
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
        status, data = send_request(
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

    def call_api(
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
            status, data = send_request(method, API + path, token=self.token, body=body, headers=headers)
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

    def fetch_all(self, path: str) -> list[dict]:
        items, page = [], 0
        while True:
            data = self.call_api("GET", f"{path}{'&' if '?' in path else '?'}page={page}&size=100")
            items += data["items"]
            page += 1
            if page >= data["totalPages"]:
                return items


# --- Company, team and settings --------------------------------------------------------------------------------------


def ensure_company(api: Session) -> int:
    api.call_api("POST", "/users/me/bootstrap")
    companies = api.call_api("GET", "/users/me/companies") or []
    mine = next((company for company in companies if company.get("companyName") == COMPANY["name"]), None)
    if mine:
        return int(mine["companyId"])
    created = api.call_api("POST", "/companies", COMPANY)
    log(f"Company '{COMPANY['name']}' created (id {created['id']})")
    return int(created["id"])


def ensure_subscription(api: Session, company: int) -> None:
    """Pays for the Pro plan with the simulated card: the demo company must not end up read-only."""
    base = f"/companies/{company}/subscription"
    current = api.call_api("GET", base)
    if not current["paymentsAvailable"] or current["status"] == "ACTIVE":
        return
    checkout = api.call_api("POST", f"{base}/checkouts", {"plan": "PRO"})
    if checkout["provider"] != "SIMULATED":
        return
    api.call_api("POST", f"{base}/checkouts/{checkout['checkoutId']}/confirm", {"result": "APPROVED"})
    log("Pro subscription paid with the simulated card")


def page_items(data) -> list[dict]:
    return data.get("items", []) if isinstance(data, dict) else (data or [])


def ensure_team(owner: Session, company: int) -> None:
    """Each team user: profile, invitation from the owner (generates the email in Mailpit) and acceptance."""
    members = {(team_member.get("email") or "").lower() for team_member in owner.fetch_all(f"/companies/{company}/members")}
    for email, _, _, role in TEAM:
        if email in members:
            continue
        member = Session(email)
        member.call_api("POST", "/users/me/bootstrap")
        owner.call_api("POST", f"/companies/{company}/invitations", {"email": email, "role": role}, ok=(201, 409))
        pending = [invitation for invitation in page_items(member.call_api("GET", "/users/me/invitations")) if int(invitation["companyId"]) == company]
        if not pending:
            raise RuntimeError(f"{email} has no pending invitation from company {company}")
        member.call_api("POST", f"/invitations/{pending[0]['invitationId']}/accept", {})
        log(f"  + {email} ({role})")


def save_settings(api: Session, base: str, **sections: dict) -> None:
    current = api.call_api("GET", f"{base}/settings")
    body = {key: value for key, value in current.items() if key not in ("companyId", "updatedAt", "updatedBy")}
    api.call_api("PUT", f"{base}/settings", {**body, **{key: {**body[key], **value} for key, value in sections.items()}})


def start_of(api: Session, base: str, today: date) -> date | None:
    """First day of the history: the date of the bank's opening balance. ``None`` if the company comes from an earlier seed."""
    day = today.isoformat()
    for account in api.call_api("GET", f"{base}/money-accounts/balances?from={day}&to={day}"):
        if account["name"] == ACCOUNTS["BANK"] and account["startingDate"]:
            return date.fromisoformat(account["startingDate"])
    if api.call_api("GET", f"{base}/invoices?size=1")["totalElements"]:
        return None
    save_settings(
        api,
        base,
        fiscal={"invoicingMode": "TRADITIONAL"},
        documents={"invoiceFooter": "Gracias por su compra. Cambios dentro de los 15 días con su factura."},
    )
    return add_months(today, -MONTHS_BACK)


def ensure_records(api: Session, path: str, name_field: str, wanted: dict[str, dict]) -> dict[str, dict]:
    existing = {row[name_field].lower(): row for row in api.fetch_all(path)}
    out = {}
    for key, body in wanted.items():
        row = existing.get(body[name_field].lower())
        if row is None:
            row = api.call_api("POST", path, body)
            log(f"  + {body[name_field]}")
        out[key] = row
    return out


def ensure_classification(api: Session, base: str) -> dict[str, dict]:
    """Category and brand of each item, by id. It creates the company's own subcategories and brands."""
    everything = {**ITEMS, **LOT_ITEMS, **SERIAL_ITEMS, **VARIANT_ITEMS}
    categories = api.call_api("GET", f"{base}/product-categories")
    main = {row["systemCode"]: row for row in categories if row["systemCode"]}
    children = {(row["parentId"], row["name"]): row["id"] for row in categories if row["parentId"]}
    brands = {row["name"]: row["id"] for row in api.call_api("GET", f"{base}/product-brands")}
    out = {}
    for key, item in everything.items():
        parent = main[item.category]
        out[key] = {"categoryId": parent["id"]}
        if key not in CLASSIFICATION:
            continue
        name, brand = CLASSIFICATION[key]
        if (parent["id"], name) not in children:
            body = {"name": name, "parentId": parent["id"], "kind": item.type}
            children[parent["id"], name] = api.call_api("POST", f"{base}/product-categories", body)["id"]
        if brand not in brands:
            brands[brand] = api.call_api("POST", f"{base}/product-brands", {"name": brand})["id"]
        out[key] = {"categoryId": children[parent["id"], name], "brandId": brands[brand]}
    return out


def product_bodies(items: dict[str, Item], suppliers: dict[str, dict], classification: dict[str, dict], first: int = 1) -> dict[str, dict]:
    bodies = {}
    for index, (key, item) in enumerate(items.items(), start=first):
        goods = item.type == "PRODUCT"
        bodies[key] = {
            "type": item.type,
            "name": item.name,
            **classification[key],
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
                "barcode": f"746000{index:06d}",
                "mainSupplierId": suppliers[item.supplier]["id"],
            }
    return bodies


def ensure_accounts(api: Session, base: str, start: date) -> dict[str, str]:
    """Id of each money account, with its opening balance. The first query creates the cash accounts; the seed adds the bank."""
    path = f"{base}/money-accounts"
    ids = {account["name"] or account["nameCode"]: account["id"] for account in api.call_api("GET", path)}
    if ACCOUNTS["BANK"] not in ids:
        ids[ACCOUNTS["BANK"]] = api.call_api("POST", path, {"name": ACCOUNTS["BANK"], "type": "BANK"})["id"]
        for key, amount in OPENING.items():
            api.call_api("PUT", f"{path}/{ids[ACCOUNTS[key]]}/starting-balance", {"amount": amount, "date": start.isoformat()})
    return {key: ids[name] for key, name in ACCOUNTS.items()}


def ensure_sequences(api: Session, base: str, start: date) -> None:
    path = f"{base}/fiscal-sequences"
    current = {sequence["series"]: sequence["rangeEnd"] for sequence in api.call_api("GET", path)["sequences"]}
    for series, last in SEQUENCES.items():
        if not current.get(series):
            api.call_api("PUT", f"{path}/{series}", {"from": 1, "to": last, "expiresOn": f"{start.year + 1}-12-31"})


# --- Recording the plan ----------------------------------------------------------------------------------------------


class Recorder:
    """Records through the API what the plan says, with the user responsible for each thing."""

    def __init__(self, owner: Session, base: str, business: Business, accounts, customers, suppliers, products) -> None:
        self.owner = owner
        self.admin, self.biller, self.cashier, self.buyer, self.accountant = (Session(TEAM[index][0]) for index in range(5))
        self.base = base
        self.business = business
        self.accounts = accounts
        self.customers = {name: customer["id"] for name, customer in customers.items()}
        self.suppliers = {name: supplier["id"] for name, supplier in suppliers.items()}
        self.products = {name: product["id"] for name, product in products.items()}
        self.ids: dict[uuid.UUID, str | None] = {}
        self.count: dict[str, int] = {}
        self.electronic = False

    def count_record(self, what: str) -> None:
        self.count[what] = self.count.get(what, 0) + 1

    def payment_body(self, method: str | None, day: date, days: int, key: uuid.UUID, account: str = "BANK") -> dict:
        if method is None:
            return {"paymentCondition": "CREDIT", "dueDate": (day + timedelta(days=days)).isoformat()}
        account = {"CASH": "PETTY" if account == "PETTY" else "CASH", "CARD": "CARD"}.get(method, "BANK")
        reference = {} if method == "CASH" else {"paymentReference": reference_of(key)}
        return {"paymentCondition": "CASH", "paymentMethod": method, "paymentAccount": self.accounts[account], **reference}

    def record_day(self, plan) -> None:
        if plan.date >= self.business.electronic_from and not self.electronic:
            if self.owner.call_api("GET", f"{self.base}/settings")["fiscal"]["invoicingMode"] != "ELECTRONIC":
                save_settings(self.owner, self.base, fiscal={"invoicingMode": "ELECTRONIC"})
                log(f"From {plan.date} on, invoices are issued with e-CF (simulated DGII)")
            self.electronic = True
        for purchase in plan.purchases:
            self.record_purchase(purchase)
        for returned in plan.returns:
            self.supplier_return(returned)
        for sale in plan.sales:
            self.record_sale(sale)
        for settlement in plan.collections:
            self.record_collection(settlement, plan.date)
        for settlement in plan.payments:
            self.record_supplier_payment(settlement, plan.date)
        self.record_opening_balances(plan.date)
        for movement in plan.movements:
            self.record_movement(movement, plan.date)
        if plan.itbis_month:
            self.pay_itbis(plan.itbis_month, plan.date)

    def record_sale(self, sale: Sale) -> str | None:
        """Id of the invoice. Repeating it returns the one already issued; ``None`` if there is no stock left."""
        if sale.key in self.ids:
            return self.ids[sale.key]
        body = {
            "customerId": self.customers[sale.customer],
            "receiptType": "CREDITO_FISCAL" if sale.tax_credit else "CONSUMIDOR_FINAL",
            "issueDate": sale.day.isoformat(),
            **self.payment_body(sale.method, sale.day, 30, sale.key),
            "status": "ISSUED",
            "lines": [self.sale_line(line) for line in sale.lines],
        }
        seller = self.admin if sale.key.int % 3 == 0 else self.biller
        try:
            self.ids[sale.key] = seller.call_api("POST", f"{self.base}/invoices", body, sale.key)["id"]
            self.count_record("invoices")
        except RuntimeError as error:
            if "Not enough stock" not in str(error):
                raise
            log(f"No stock for a sale on {sale.day}: skipped")
            self.ids[sale.key] = None
        return self.ids[sale.key]

    def sale_line(self, line: Line) -> dict:
        item = ITEMS[line.item]
        return {"productId": self.products[line.item], "quantity": str(line.quantity), "unitPrice": str(item.price),
                "discountPercent": f"{line.discount}.00", "itbisRate": f"{item.rate}.00", "itbisExempt": item.rate == 0}  # fmt: skip

    def record_purchase(self, purchase: Purchase) -> str:
        if purchase.key in self.ids:
            return self.ids[purchase.key]
        body = {
            "type": purchase.type,
            "supplierId": self.suppliers[purchase.supplier],
            "documentDate": purchase.day.isoformat(),
            "receiptType": "CREDITO_FISCAL",
            "ncf": purchase.ncf,
            **self.payment_body(purchase.method, purchase.day, 30, purchase.key, purchase.account),
            "status": "REGISTERED",
        }
        if purchase.withholding:
            body["withholding"] = purchase.withholding
        if purchase.type == "PURCHASE":
            body |= {"receptionStatus": "COMPLETE", "warehouse": "Almacén general", "lines": [self.cost_line(name, quantity) for name, quantity in purchase.items]}
        elif purchase.type == "ASSET":
            line = {"description": purchase.concept, "quantity": str(purchase.quantity), "unitCost": str(round_money(purchase.amount)), "itbisRate": f"{purchase.rate}.00"}
            body |= {"assetCategory": purchase.category, "lines": [line]}
        else:
            body["expense"] = {"category": purchase.category, "concept": purchase.concept, "amount": str(round_money(purchase.amount)), "itbisRate": f"{purchase.rate}.00"}
            if purchase.supplier == "combustible":
                body["servicesAmount"] = "0.00"
        taxes = {}
        if purchase.shared:
            taxes["itbisProportional"] = str(round_money(purchase.amount * purchase.rate / 100))
        if purchase.telecom:
            taxes |= {"selectiveTax": str(round_money(purchase.amount * 10 / 100)), "otherTaxes": str(round_money(purchase.amount * 2 / 100))}
        if taxes:
            body["taxes"] = taxes
        user = self.accountant if purchase.type == "EXPENSE" else self.buyer
        self.ids[purchase.key] = user.call_api("POST", f"{self.base}/purchases", body, purchase.key)["id"]
        self.count_record("purchases and expenses")
        return self.ids[purchase.key]

    def cost_line(self, name: str, quantity: int) -> dict:
        item = ITEMS[name]
        return {"productId": self.products[name], "quantity": str(quantity), "unitCost": str(item.cost), "itbisRate": f"{item.rate}.00"}

    def supplier_return(self, supplier_return: SupplierReturn) -> None:
        path = f"{self.base}/purchases/{self.record_purchase(supplier_return.purchase)}/supplier-notes"
        net = ITEMS[supplier_return.item].cost * supplier_return.quantity
        body = {
            "kind": "CREDIT",
            "ncf": supplier_return.ncf,
            "noteDate": supplier_return.purchase.day.isoformat(),
            "reason": "Paquetes recibidos con humedad",
            "goodsAmount": str(round_money(net)),
            "servicesAmount": "0.00",
            "itbis": str(round_money(net * ITEMS[supplier_return.item].rate / 100)),
            "returned": [{"productId": self.products[supplier_return.item], "quantity": str(supplier_return.quantity)}],
            "purchaseVersion": self.buyer.call_api("GET", path)["purchaseVersion"],
        }
        self.buyer.call_api("POST", path, body, supplier_return.key)
        self.count_record("supplier notes")

    def record_collection(self, settlement: Settlement, day: date) -> None:
        invoice = self.record_sale(settlement.document)
        if invoice:
            self.record_settlement(self.cashier, "receivables", "invoices", "invoiceVersion", invoice, settlement, day)

    def record_supplier_payment(self, settlement: Settlement, day: date) -> None:
        self.record_settlement(self.accountant, "payables", "purchases", "purchaseVersion", self.record_purchase(settlement.document), settlement, day)

    def record_settlement(self, user: Session, kind: str, path: str, version: str, doc: str, settlement: Settlement, day: date) -> None:
        detail = user.call_api("GET", f"{self.base}/{kind}/{doc}")
        balance = Decimal(detail["balance"])
        amount = min(balance, settlement.part or balance)
        if not amount or any(payment["paymentDate"] == day.isoformat() for payment in detail["payments"]):
            return
        body = {
            "amount": str(amount),
            "paymentDate": day.isoformat(),
            "method": settlement.method,
            "account": self.accounts["CASH" if settlement.method == "CASH" else "BANK"],
            **({} if settlement.method == "CASH" else {"reference": reference_of(settlement.key)}),
            version: detail[version],
        }
        if settlement.itbis_withheld:
            body["itbisWithheld"] = str(settlement.itbis_withheld)
        user.call_api("POST", f"{self.base}/{path}/{doc}/payments", body, settlement.key)
        self.count_record("collections" if kind == "receivables" else "payments")

    def record_opening_balances(self, day: date) -> None:
        for kind, rows, user, path, version, field in (
            ("receivables", OPENING_RECEIVABLES, self.cashier, "invoices", "invoiceVersion", "invoice"),
            ("payables", OPENING_PAYABLES, self.accountant, "purchases", "purchaseVersion", "purchase"),
        ):
            for _, number, _, _, _, paid_on in rows:
                if paid_on != (day - self.business.start).days:
                    continue
                found = [record for record in user.fetch_all(f"{self.base}/{kind}?search={number}") if record[f"{field}Number"] == number]
                if found:
                    settlement = Settlement(self.business.make_key("opening", number), None, "TRANSFER")
                    self.record_settlement(user, kind, path, version, found[0][f"{field}Id"], settlement, day)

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
            self.accountant.call_api("POST", f"{self.base}/{kind}/opening-balances/import", {"validateOnly": False, "rows": body})

    def record_movement(self, movement: Movement, day: date) -> None:
        body = {"type": movement.type, "date": day.isoformat(), "concept": movement.concept, "account": self.accounts[movement.account], "amount": str(movement.amount),
                "reference": reference_of(movement.key)}  # fmt: skip
        if movement.type == "INTERNAL_TRANSFER":
            body["destinationAccount"] = self.accounts[movement.destination]
        else:
            body |= {"category": movement.category, "method": "TRANSFER", "party": movement.party, "taxType": movement.tax_type or None}
        self.accountant.call_api("POST", f"{self.base}/movements", body, movement.key)
        self.count_record("movements")

    def pay_itbis(self, month: date, day: date) -> None:
        """Files the month: saves the IT-1 draft and pays its total, as the screen calculates it."""
        query = f"month={month:%Y-%m}"
        sales = self.accountant.call_api("GET", f"{self.base}/reports/it1/sales?{query}")
        purchases = self.accountant.call_api("GET", f"{self.base}/reports/it1/purchases?{query}")
        credit = Decimal(sales["carriedCredit"] or 0)
        due = itbis_due(sales, purchases) - credit
        withheld = sum((Decimal(amount) for amount in purchases["withheld"].values()), Decimal(0))
        zero = ("importItbis", "importItbisProportional", "adjustmentAmount", "cardWithheld", "stateWithheld", "compensable",
                "paymentsOnAccount", "compensations", "withholdingPaymentsOnAccount")  # fmt: skip
        draft = dict.fromkeys(zero, "0.00") | {"adjustmentCount": 0, "previousCredit": str(credit), "newCredit": str(max(-due, round_money(0)))}
        self.accountant.call_api("PUT", f"{self.base}/reports/it1/draft?{query}", draft)
        total = max(due, Decimal(0)) + withheld
        concept = f"IT-1 de {month:%m/%Y}: ITBIS"
        if total:
            self.record_movement(Movement(self.business.make_key("it1", month), "EXPENSE", concept, total, "BANK", "TAX_PAYMENT", party="DGII", tax_type="ITBIS"), day)


def reference_of(key: uuid.UUID) -> str:
    """Stable bank reference, nine digits long."""
    return f"{key.int % 10**9:09d}"


def itbis_due(sales: dict, purchases: dict) -> Decimal:
    """IT-1 boxes 26, 27 and 33, without what is entered by hand. Negative: credit balance."""

    def to_decimal(value) -> Decimal:
        return Decimal(value)

    operations = (to_decimal(sales["fiscalCredit"]["amount"]) + to_decimal(sales["consumer"]["amount"])
                  - to_decimal(sales["creditNotes"]["amount"]) + to_decimal(sales["lateCreditNotes"]["amount"]))  # fmt: skip
    taxed = operations - to_decimal(sales["exempt"])
    rates = ((sales["taxed18"], 18), (sales["taxed16"], 16), (sales["assetSales"], 18))
    charged = sum((round_money(to_decimal(base) * rate / 100) for base, rate in rates), Decimal(0))
    shared = purchases["proportional"]
    deductible = sum((to_decimal(amount) for amount in purchases["deductible"].values()), Decimal(0))
    deductible += sum((round_money(to_decimal(amount) * taxed / operations) for amount in shared.values()), Decimal(0)) if operations else 0
    return charged - deductible - to_decimal(sales["itbisWithheld"])


# --- What carries today's date ---------------------------------------------------------------------------------------


def cash_shift(recorder: Recorder, upcoming: list, today: date) -> str | None:
    """One cash register shift for the day (they cannot be backdated): collects two invoices that were about to be paid and closes balanced."""
    iso, base, cashier = today.isoformat(), recorder.base, recorder.cashier
    if page_items(cashier.call_api("GET", f"{base}/cash-sessions?from={iso}&to={iso}&size=1")):
        return None
    session = cashier.call_api("POST", f"{base}/cash-sessions", {"openingFloat": "2000.00", "durationHours": 8}, recorder.business.make_key("shift", iso))
    version, collected = session["version"], 0
    for settlement in upcoming:
        if collected == 2:
            break
        if settlement.document.day > today or settlement.itbis_withheld or settlement.part:
            continue
        invoice = recorder.record_sale(settlement.document)
        detail = cashier.call_api("GET", f"{base}/receivables/{invoice}") if invoice else {"balance": "0"}
        if not Decimal(detail["balance"]):
            continue
        cash = settlement.method == "CASH"
        tender = {"method": "CASH" if cash else "TRANSFER", "account": recorder.accounts["CASH" if cash else "BANK"], "amount": detail["balance"]}
        result = cashier.call_api(
            "POST",
            f"{base}/cash-sessions/{session['id']}/collections",
            {
                "invoiceId": invoice,
                "invoiceVersion": detail["invoiceVersion"],
                "sessionVersion": version,
                "tenders": [tender if cash else {**tender, "reference": reference_of(settlement.key)}],
            },
            recorder.business.make_key("shift", iso, invoice),
        )
        version, collected = result["session"]["version"], collected + 1
    current = cashier.call_api("GET", f"{base}/cash-sessions/{session['id']}")
    cashier.call_api(
        "POST",
        f"{base}/cash-sessions/{session['id']}/close",
        {"countedCash": current["totals"]["expectedCash"], "notes": None, "version": current["version"]},
        recorder.business.make_key("shift-close", iso),
    )
    return f"{session['number']} with {collected} collections"


def ensure_branch(recorder: Recorder) -> None:
    """The second warehouse and what was counted in it. That of the main one is not touched: the plan of each day counts on it."""
    base, buyer = recorder.base, recorder.buyer
    warehouses = buyer.call_api("GET", f"{base}/warehouses")
    branch = next((warehouse for warehouse in warehouses if warehouse["code"] == BRANCH["code"]), None) or buyer.call_api("POST", f"{base}/warehouses", BRANCH)
    if buyer.fetch_all(f"{base}/inventory/levels?warehouseId={branch['id']}"):
        return
    lines = [{"productId": recorder.products[name], "expectedStock": "0", "countedStock": str(units)} for name, units in BRANCH_STOCK.items()]
    body = {"warehouseId": branch["id"], "reason": "COUNT", "notes": "Conteo inicial de la sucursal", "lines": lines}
    buyer.call_api("POST", f"{base}/products/stock-adjustments", body, recorder.business.make_key("branch", branch["id"]))
    log(f"{BRANCH['name']}: {len(lines)} products")


def ensure_transfers(recorder: Recorder) -> None:
    """One received and one on the way. Each step is only done if it is missing."""
    base, buyer = f"{recorder.base}/inventory/transfers", recorder.buyer
    warehouses = buyer.call_api("GET", f"{recorder.base}/warehouses")
    branch = next(warehouse["id"] for warehouse in warehouses if warehouse["code"] == BRANCH["code"])
    main = next(warehouse["id"] for warehouse in warehouses if warehouse["isDefault"])
    if branch == main:
        return
    for name, units, arrived in TRANSFERS:
        lines = [{"productId": recorder.products[name], "quantity": str(units)}]
        draft = {"fromWarehouseId": branch, "toWarehouseId": main, "notes": "Reposición del almacén principal", "lines": lines}
        transfer = buyer.call_api("POST", base, draft, recorder.business.make_key("transfer", name))
        if transfer["status"] == "DRAFT":
            transfer = buyer.call_api("POST", f"{base}/{transfer['id']}/send", {"version": transfer["version"]},
                                  recorder.business.make_key("transfer-send", name))  # fmt: skip
        if arrived and transfer["status"] == "IN_TRANSIT":
            transfer = buyer.call_api("POST", f"{base}/{transfer['id']}/receive", {"version": transfer["version"], "lines": lines},
                                  recorder.business.make_key("transfer-receive", name))  # fmt: skip
        log(f"Transfer {transfer['number']}: {transfer['status']}")


def ensure_lots(recorder: Recorder, suppliers: dict[str, dict], today: date) -> None:
    """Products controlled by lot, with what was counted of each one. Only once: the dates are those of the first time."""
    bodies = product_bodies(LOT_ITEMS, suppliers, ensure_classification(recorder.buyer, recorder.base), first=len(ITEMS) + 1)
    for name, body in bodies.items():
        body |= {"tracking": "LOT", "maxStock": str(2 * sum(units for _, _, units in LOTS[name]))}
    products = ensure_records(recorder.buyer, f"{recorder.base}/products", "name", bodies)
    for name, product in products.items():
        if recorder.buyer.fetch_all(f"{recorder.base}/inventory/lots?productId={product['id']}"):
            continue
        lines = [{"productId": product["id"], "lot": lot, "expiresOn": str(today + timedelta(days=days)), "expectedStock": "0", "countedStock": str(units)}
                 for lot, days, units in LOTS[name]]  # fmt: skip
        body = {"reason": "COUNT", "notes": "Conteo inicial de los lotes", "lines": lines}
        recorder.buyer.call_api("POST", f"{recorder.base}/products/stock-adjustments", body, recorder.business.make_key("lots", name, today))
        log(f"{product['name']}: {len(lines)} lots")


def ensure_serials(recorder: Recorder, suppliers: dict[str, dict], today: date) -> None:
    """Products with serial numbers: the purchase that brought them and the sale of some. Each step is only done if it is missing."""
    base, key, iso = recorder.base, recorder.business.make_key, today.isoformat()
    due = (today + timedelta(days=30)).isoformat()
    bodies = product_bodies(SERIAL_ITEMS, suppliers, ensure_classification(recorder.buyer, base), first=len(ITEMS) + len(LOT_ITEMS) + 1)
    for name, body in bodies.items():
        body |= {"tracking": "SERIAL", "warrantyMonths": WARRANTY_MONTHS, "maxStock": str(2 * len(SERIALS[name]))}
    products = ensure_records(recorder.buyer, f"{base}/products", "name", bodies)
    for name, product in products.items():
        item, serials, sold = SERIAL_ITEMS[name], SERIALS[name], SERIALS_SOLD[name]
        path = f"{base}/inventory/serials?productId={product['id']}"
        tax = {"itbisRate": f"{item.rate}.00"}
        if not recorder.buyer.fetch_all(path):
            line = {"productId": product["id"], "quantity": str(len(serials))}
            body = {"type": "PURCHASE", "supplierId": recorder.suppliers[item.supplier], "documentDate": iso, "receiptType": "CREDITO_FISCAL",
                    "ncf": recorder.business.make_ncf(item.supplier, today, 9), "paymentCondition": "CREDIT", "dueDate": due,
                    "status": "REGISTERED", "receptionStatus": "PENDING", "lines": [{**line, "unitCost": str(item.cost), **tax}]}  # fmt: skip
            purchase = recorder.buyer.call_api("POST", f"{base}/purchases", body, key("serials-purchase", name, today))
            if purchase["receptionStatus"] == "PENDING":
                reception = {"receptionDate": iso, "notes": None, "purchaseVersion": purchase["version"], "lines": [{**line, "serials": serials}]}
                recorder.buyer.call_api("POST", f"{base}/purchases/{purchase['id']}/receptions", reception, key("serials-reception", name, today))
        for _ in range(20):  # They enter the stock when the catalog receives the event of the reception.
            units = recorder.buyer.fetch_all(path)
            if units:
                break
            time.sleep(3)
        if {unit["serial"] for unit in units if unit["status"] == "IN_STOCK"} >= set(sold):
            line = {"productId": product["id"], "quantity": str(len(sold)), "unitPrice": str(item.price), "discountPercent": "0.00", **tax,
                    "itbisExempt": item.rate == 0, "serials": sold}  # fmt: skip
            body = {"customerId": recorder.customers[SERIALS_CUSTOMER], "receiptType": "CREDITO_FISCAL", "issueDate": iso,
                    "paymentCondition": "CREDIT", "dueDate": due, "status": "ISSUED", "lines": [line]}  # fmt: skip
            recorder.biller.call_api("POST", f"{base}/invoices", body, key("serials-sale", name, today))
            log(f"{product['name']}: {len(serials)} serial numbers, {len(sold)} sold")


def ensure_variants(recorder: Recorder, suppliers: dict[str, dict]) -> None:
    """Items with variants and all their combinations. Each step is only done if it is missing."""
    bodies = product_bodies(VARIANT_ITEMS, suppliers, ensure_classification(recorder.buyer, recorder.base))
    for body in bodies.values():
        # The variants have the stock, the location and the barcode.
        for field in ("initialStock", "minStock", "maxStock", "location", "barcode"):
            del body[field]
        body["trackInventory"] = False
    products = ensure_records(recorder.buyer, f"{recorder.base}/products", "name", bodies)
    for name, product in products.items():
        path = f"{recorder.base}/products/{product['id']}"
        current = recorder.buyer.call_api("GET", path)
        if current["hasVariants"]:
            continue
        variants = [{"values": list(values), "initialStock": str(units)} for values, units in VARIANT_STOCK[name].items()]
        attributes = [{"name": attribute, "values": values} for attribute, values in VARIANT_ATTRIBUTES[name].items()]
        body = {"version": current["version"], "attributes": attributes, "variants": variants, "trackInventory": True, "tracking": "NONE",
                "minStock": str(VARIANT_ITEMS[name].minimum)}  # fmt: skip
        recorder.buyer.call_api("POST", f"{path}/variants", body)
        log(f"{product['name']}: {len(variants)} variants")


def ensure_price_lists(recorder: Recorder) -> None:
    """After the items they give a price to. A list that is already there is left as it is."""
    path = f"{recorder.base}/price-lists"
    existing = {row["name"] for row in recorder.buyer.call_api("GET", path)}
    missing = {name: plan for name, plan in PRICE_LISTS.items() if name not in existing}
    if not missing:
        return
    ids = {row["name"]: row["id"] for row in recorder.buyer.fetch_all(f"{recorder.base}/products")}
    everything = {**SERIAL_ITEMS, **VARIANT_ITEMS}
    for name, plan in missing.items():
        items = [
            {"productId": ids[everything[key].name], "percent": percent, "minQuantity": minimum}
            for key, prices in plan["items"].items()
            for percent, minimum in prices
        ]
        recorder.buyer.call_api("POST", path, {"name": name, "active": True, "customerCategories": plan["customerCategories"], "items": items})
        log(f"Price list {name}: {len(items)} prices")


def ensure_revaluation(recorder: Recorder) -> None:
    """One change of the unit cost. The key makes a second run return the one already recorded."""
    name, cost, reason = REVALUATION
    body = {"productId": recorder.products[name], "unitCost": cost, "reason": reason}
    done = recorder.buyer.call_api("POST", f"{recorder.base}/inventory/revaluations", body, recorder.business.make_key("revaluation", name))
    log(f"Revaluation {done['number']}")


def seed_extras(recorder: Recorder, plans: list, today: date) -> None:
    """Once: what can only be dated today, so that no module is left empty. The quotes go last and mark that it finished."""
    base, key = recorder.base, recorder.business.make_key
    if recorder.biller.call_api("GET", f"{base}/quotes?size=1")["totalElements"]:
        return
    credit_note(recorder, plans, today)
    drafts_and_received(recorder, today)
    for month in (add_months(today, offset) for offset in range(-MONTHS_BACK, 0)):
        reconcile_bank(recorder, month)
    last_closed = add_months(today, -2)
    if last_closed >= recorder.business.start:
        recorder.accountant.call_api("POST", f"{base}/month-closing/close", {"month": f"{last_closed:%Y-%m}"}, ok=(200, 201, 409))
    # Everything filed except the previous month: it is what the accountant still has pending.
    for month in (add_months(today, offset) for offset in range(-MONTHS_BACK, -1)):
        due = add_months(month, 1)
        for form, day in (("606", 12), ("607", 12), ("608", 13), ("IT1", 18)):
            filing = {"month": f"{month:%Y-%m}", "form": form, "filedOn": due.replace(day=day).isoformat()}
            recorder.accountant.call_api("POST", f"{base}/tax-filings/mark", filing, ok=(200, 201, 409))
    overdue = [receivable for receivable in recorder.accountant.fetch_all(f"{base}/receivables?status=OVERDUE") if receivable["customerName"].startswith("Constructora")]
    if overdue:
        recorder.accountant.call_api("POST", f"{base}/receivables/{overdue[0]['invoiceId']}/reminders", {"includeOverdue": True}, ok=(200, 400))
    voids = {"from": SEQUENCES["B01"] - 9, "to": SEQUENCES["B01"], "reason": "Talonario con errores de impresión", "dgiiType": "02"}
    recorder.owner.call_api("POST", f"{base}/fiscal-sequences/B01/voids", voids, ok=(200, 201, 400))

    def ensure_recurring_invoice(name: str, customer: str, next_date: date, item: Line, notes: str) -> dict:
        body = {"customerId": recorder.customers[customer], "frequency": "MONTHLY", "nextDate": next_date.isoformat(), "creditDays": 30,
                "notes": notes, "lines": [recorder.sale_line(item)]}  # fmt: skip
        return recorder.biller.call_api("POST", f"{base}/recurring-invoices", body, key("recurring", name))

    ensure_recurring_invoice("clinica", "clinica", today, Line("mantenimiento", 2), "Iguala de mantenimiento de equipos")
    ensure_recurring_invoice("hotel", "hotel", add_months(today, 1), Line("consultoria", 4), "Consultoría mensual de sistemas")
    paused = ensure_recurring_invoice("colegio", "colegio", add_months(today, 1), Line("mantenimiento", 1), "Mantenimiento del laboratorio")
    if paused["status"] == "ACTIVE":
        recorder.biller.call_api("PUT", f"{base}/recurring-invoices/{paused['id']}/status", {"status": "PAUSED", "version": paused["version"]})

    def ensure_quote(name: str, customer: str, days: int, lines: list[Line], notes: str) -> dict:
        body = {"customerId": recorder.customers[customer], "validUntil": (today + timedelta(days=days)).isoformat(), "notes": notes,
                "lines": [recorder.sale_line(line) for line in lines]}  # fmt: skip
        return recorder.biller.call_api("POST", f"{base}/quotes", body, key("quote", name))

    accepted = ensure_quote("colegio", "colegio", 15, [Line("resma", 10), Line("folder", 5)], "Material para el segundo semestre")
    if accepted["status"] == "OPEN":
        recorder.biller.call_api("POST", f"{base}/quotes/{accepted['id']}/invoice", {"version": accepted["version"]})
    rejected = ensure_quote("constructora", "constructora", 7, [Line("silla", 4)], "Mobiliario de la oficina de obra")
    if rejected["status"] == "OPEN":
        recorder.biller.call_api("PUT", f"{base}/quotes/{rejected['id']}/status", {"status": "REJECTED", "version": rejected["version"]})
    ensure_quote("maria", "maria", 15, [Line("toner", 1), Line("resma", 3)], "Precio válido por 15 días")
    ensure_quote("hotel", "hotel", 30, [Line("desinfectante", 30, 5), Line("cafe", 40, 5)], "Suministro de enero, con 5 % por volumen")


def credit_note(recorder: Recorder, plans: list, today: date) -> None:
    """The customer returns part of a recent sale on credit that has not been collected."""
    recent = [candidate for plan in reversed(plans) for candidate in plan.sales if (today - candidate.day).days >= 2 and candidate.method is None and candidate.lines[0].item in ("resma", "toner", "folder")]
    for sale in recent[:5]:
        invoice = recorder.record_sale(sale)
        for _ in range(20):
            detail = recorder.admin.call_api("GET", f"{recorder.base}/invoices/{invoice}")
            if not detail["electronic"] or detail["electronic"]["status"].startswith("ACCEPTED"):
                break
            time.sleep(3)
        if detail["paymentStatus"] != "PENDING":
            continue
        body = {"invoiceVersion": detail["version"], "reason": "Llegaron unidades con el empaque dañado", "restock": True,
                "lines": [{"line": 0, "quantity": "1"}]}  # fmt: skip
        recorder.admin.call_api("POST", f"{recorder.base}/invoices/{invoice}/credit-notes", body, recorder.business.make_key("credit-note"))
        return


def drafts_and_received(recorder: Recorder, today: date) -> None:
    """One draft purchase, another half received and the inbox of suppliers' e-CFs."""
    base, key, iso = recorder.base, recorder.business.make_key, today.isoformat()

    def ensure_purchase_order(name: str, supplier: str, items: list[tuple[str, int]], status: str, order: int) -> dict:
        body = {"type": "PURCHASE", "supplierId": recorder.suppliers[supplier], "documentDate": iso, "receiptType": "CREDITO_FISCAL",
                "ncf": recorder.business.make_ncf(supplier, today, order), "paymentCondition": "CREDIT", "dueDate": (today + timedelta(days=30)).isoformat(),
                "status": status, "receptionStatus": "PENDING", "lines": [recorder.cost_line(item_name, quantity) for item_name, quantity in items]}  # fmt: skip
        return recorder.buyer.call_api("POST", f"{base}/purchases", body, key("order", name))

    ensure_purchase_order("draft", "muebles", [("silla", 6)], "DRAFT", 7)
    partial = ensure_purchase_order("partial", "tecno", [("toner", 20), ("hdmi", 30)], "REGISTERED", 8)
    if partial["receptionStatus"] == "PENDING":
        body = {"receptionDate": iso, "notes": "Faltan cables: llegan en el próximo envío", "purchaseVersion": partial["version"],
                "lines": [{"productId": recorder.products["toner"], "quantity": "20"}, {"productId": recorder.products["hdmi"], "quantity": "10"}]}  # fmt: skip
        recorder.buyer.call_api("POST", f"{base}/purchases/{partial['id']}/receptions", body, key("reception"))

    inbox = f"{base}/received-invoices"
    if recorder.buyer.call_api("GET", f"{inbox}?size=1")["totalElements"] or not recorder.buyer.call_api("GET", f"{inbox}?size=1")["simulated"]:
        return
    approved, rejected = (recorder.buyer.call_api("POST", f"{inbox}/simulation", {"supplierId": recorder.suppliers["sol"]}) for _ in range(2))
    recorder.buyer.call_api("POST", f"{inbox}/simulation", {"supplierId": recorder.suppliers["tecno"]})
    recorder.buyer.call_api("POST", f"{inbox}/simulation", {"supplierId": recorder.suppliers["telefono"], "kind": "TELECOM"})
    recorder.buyer.call_api("POST", f"{inbox}/{approved['id']}/response", {"decision": "APPROVED"})
    reason = "No pedimos esta mercancía: la factura está repetida"
    recorder.buyer.call_api("POST", f"{inbox}/{rejected['id']}/response", {"decision": "REJECTED", "reason": reason})


def reconcile_bank(recorder: Recorder, month: date) -> None:
    """Imports the bank statement and reconciles it. Some items from the last month are left to review."""
    user, open_month = recorder.accountant, add_months(month, 1) == add_months(date.today(), 0)
    base = f"{recorder.base}/money-accounts/{recorder.accounts['BANK']}/reconciliation"
    period = f"from={month}&to={add_months(month, 1) - timedelta(days=1)}"
    if user.call_api("GET", f"{base}?{period}&size=1")["totalElements"]:
        return
    movements = sorted(user.fetch_all(f"{base}/movements?{period}"), key=lambda movement: (movement["date"], movement["number"]))
    if open_month:
        movements = movements[:-2]  # Not yet in the bank.
    groups: dict[str, list[dict]] = {}
    for movement in movements:  # The bank settles the cards in one line, already net of its commission.
        # A movement that nobody described has no concept.
        cards = "tarjeta" in (movement["concept"] or "")
        groups.setdefault(f"cards:{movement['date']}" if cards else movement["id"], []).append(movement)
    rows, seen = [], {}
    for group in groups.values():
        amount = sum((Decimal(movement["amount"]) for movement in group), Decimal(0))
        who = (group[0]["party"] or group[0]["concept"] or group[0]["sourceNumber"]).upper()
        row = {"date": group[0]["date"], "description": f"{'CR' if amount > 0 else 'DB'} {who}"[:120],
               "reference": group[0]["reference"] or "", "amount": str(amount)}  # fmt: skip
        same = tuple(row.values())
        seen[same] = seen.get(same, 0) + 1
        rows.append({**row, "occurrence": seen[same]})
    if open_month:
        rows.append({"date": rows[-1]["date"], "description": "DB IMPUESTO 0.15% LEY 288-04", "reference": "", "amount": "-412.35", "occurrence": 1})
    for index in range(0, len(rows), 100):
        user.call_api("POST", f"{base}/statement-lines/import", {"rows": rows[index : index + 100], "validateOnly": False})
    if not open_month:
        by_reference = {(movement_group[0]["date"], movement_group[0]["reference"]): [movement["id"] for movement in movement_group] for movement_group in groups.values()}
        user.call_api("POST", f"{base}/suggestions", {"from": str(month), "to": str(add_months(month, 1) - timedelta(days=1))})
        for line in user.fetch_all(f"{base}?{period}&status=PENDING"):
            ids = by_reference.get((line["date"], line["reference"]))
            if ids:
                user.call_api("PUT", f"{base}/statement-lines/{line['id']}/movements", {"movementIds": ids})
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
    customers = ensure_records(owner, f"{base}/customers", "fullName", CUSTOMERS)
    suppliers = ensure_records(owner, f"{base}/suppliers", "name", SUPPLIERS)
    products = ensure_records(owner, f"{base}/products", "name", product_bodies(ITEMS, suppliers, ensure_classification(owner, base)))
    accounts = ensure_accounts(owner, base, start)
    ensure_sequences(owner, base, start)
    if not HISTORY:
        log(f"Done in {time.monotonic() - started:.0f}s, without history. User (password DEV_SEED_PASSWORD): {EMAIL}")
        return

    recorder = Recorder(owner, base, Business(company, start), accounts, customers, suppliers, products)
    latest = owner.call_api("GET", f"{base}/invoices?size=1&sort=-issueDate")["items"]
    first = date.fromisoformat(latest[0]["issueDate"]) if latest else start
    if not latest:
        recorder.import_openings()
    plans = recorder.business.build_days(today + timedelta(days=10))
    log(f"Company {company}: from {first} to {today}...")
    for plan in plans:
        if first <= plan.date <= today:
            recorder.record_day(plan)
            if plan.date.day == 1:
                log(f"  {plan.date:%m/%Y}...")
    log("Recorded: " + ", ".join(f"{count} {what}" for what, count in recorder.count.items()))
    shift = cash_shift(recorder, [settlement for day_plan in plans if day_plan.date > today for settlement in day_plan.collections], today)
    log(f"Cash register: {'shift ' + shift if shift else 'already opened today'}")
    ensure_branch(recorder)
    ensure_transfers(recorder)
    ensure_lots(recorder, suppliers, today)
    ensure_serials(recorder, suppliers, today)
    ensure_variants(recorder, suppliers)
    ensure_price_lists(recorder)
    ensure_revaluation(recorder)
    seed_extras(recorder, [day_plan for day_plan in plans if day_plan.date <= today], today)
    log(
        f"Done in {time.monotonic() - started:.0f}s. Users (password DEV_SEED_PASSWORD): {EMAIL} (OWNER), "
        + ", ".join(f"{email} ({role})" for email, _, _, role in TEAM)
    )


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as error:
        sys.exit(f"[dev-seed] ERROR: {error}")
