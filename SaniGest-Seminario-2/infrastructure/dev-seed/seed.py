"""Datos de demo para desarrollo local: se ejecuta solo con ``docker compose up`` (servicio ``dev-seed`` de
``compose.override.yml``, que producción no carga porque usa ``-f compose.yml -f compose.prod.yml``).

1. En Keycloak (API de administración): un cliente público ``sanigest-dev-seeder`` con *direct grants* y el usuario
   demo con el correo ya verificado. Solo existen en local.
2. Con el token del usuario demo, por el gateway: perfil (``/users/me/bootstrap``), su empresa y, por la API normal,
   clientes, productos, proveedores y ``DEV_SEED_DAYS`` días de facturas, compras, gastos y activos. Cada servicio
   guarda lo suyo con sus reglas (números, NCF, stock, cuentas por cobrar y por pagar) y analítica se llena por los
   eventos.

Idempotente e incremental: cada documento lleva una ``Idempotency-Key`` derivada de la fecha, y en los arranques
siguientes solo se completan los días desde la última factura. Solo usa la biblioteca estándar.
"""

from __future__ import annotations

import json
import os
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import date, timedelta
from decimal import Decimal

KEYCLOAK = os.environ.get("KEYCLOAK_URL", "http://keycloak:8080")
REALM = os.environ.get("KEYCLOAK_REALM", "sanigest")
ADMIN_USER = os.environ["KEYCLOAK_ADMIN_USERNAME"]
ADMIN_PASSWORD = os.environ["KEYCLOAK_ADMIN_PASSWORD"]
API = os.environ.get("GATEWAY_URL", "http://gateway-service:8082").rstrip("/")
API_AUDIENCE = os.environ.get("SANIGEST_API_AUDIENCE", "sanigest-api")
CLIENT_ID = "sanigest-dev-seeder"
EMAIL = os.environ.get("DEV_SEED_EMAIL", "demo@sanigest.local")
PASSWORD = os.environ.get("DEV_SEED_PASSWORD", "SaniGestDemo2026")
DAYS = int(os.environ.get("DEV_SEED_DAYS", "90"))
SEED = int(os.environ.get("DEV_SEED_RANDOM", "11"))
# Intervalo mínimo entre escrituras: algo por debajo del límite del gateway.
WRITE_INTERVAL = 60 / float(os.environ.get("DEV_SEED_WRITES_PER_MINUTE", "55"))
NS = uuid.UUID("0b9d7f52-3c43-4a7e-8f0e-5d1f2a6c9e01")

# Equipo de la empresa demo: uno por rol, todos con DEV_SEED_PASSWORD. El dueño es DEV_SEED_EMAIL.
TEAM = [
    ("admin@sanigest.local", "Andrea", "Administradora", "ADMIN"),
    ("facturador@sanigest.local", "Félix", "Facturador", "BILLER"),
    ("cajero@sanigest.local", "Carla", "Cajera", "CASHIER"),
    ("compras@sanigest.local", "Pedro", "Compras", "PURCHASING_MANAGER"),
    ("contador@sanigest.local", "Luisa", "Contadora", "ACCOUNTANT"),
    ("lector@sanigest.local", "Víctor", "Lector", "VIEWER"),
]

# Dueño de SaniGest para el panel de plataforma. No pertenece a ninguna empresa. Al entrar por primera vez, Keycloak le
# pide configurar la verificación en dos pasos. En un ambiente real el rol se da con platform-admin.sh.
PLATFORM = "plataforma@sanigest.local"

COMPANY = {
    "name": "Comercial Demo",
    "legalName": "Comercial Demo SRL",
    "taxId": "401007551",
    "companyType": "PERSONA_JURIDICA",
    "economicActivity": "COMERCIO",
    "email": "contacto@demo.sanigest.local",
    "province": "Santo Domingo",
    "municipality": "Santo Domingo Este",
    "currency": "DOP",
    "address": "Av. San Vicente de Paúl 100",
}
CUSTOMERS = [
    {
        "customerType": "INDIVIDUAL",
        "fullName": "María Fernández",
        "paymentTerm": "BOTH",
        "category": "FREQUENT",
        "primaryPhone": "809-555-0101",
        "email": "maria.fernandez@demo.sanigest.local",
    },
    {
        "customerType": "INDIVIDUAL",
        "fullName": "José Ramírez",
        "paymentTerm": "CASH",
        "category": "REGULAR",
        "primaryPhone": "829-555-0102",
        "email": "jose.ramirez@demo.sanigest.local",
    },
    {
        "customerType": "LEGAL_ENTITY",
        "fullName": "Comercial Duarte SRL",
        "paymentTerm": "BOTH",
        "category": "WHOLESALE",
        "primaryPhone": "809-555-0103",
        "email": "compras@duarte.sanigest.local",
    },
    {
        "customerType": "LEGAL_ENTITY",
        "fullName": "Clínica San Rafael",
        "paymentTerm": "BOTH",
        "category": "CORPORATE",
        "primaryPhone": "809-555-0104",
        "email": "administracion@sanrafael.sanigest.local",
    },
    {
        "customerType": "INDIVIDUAL",
        "fullName": "Ana Martínez",
        "paymentTerm": "CASH",
        "category": "REGULAR",
        "primaryPhone": "849-555-0105",
        "email": "ana.martinez@demo.sanigest.local",
    },
]
PRODUCTS = [
    ("PRODUCT", "Resma de papel carta", "OFFICE_SUPPLIES", "PACKAGE", "210.00", "325.00"),
    ("PRODUCT", "Tóner láser negro", "TECHNOLOGY", "UNIT", "1650.00", "2450.00"),
    ("PRODUCT", "Cable HDMI 2 m", "TECHNOLOGY", "UNIT", "260.00", "480.00"),
    ("PRODUCT", "Desinfectante 1 galón", "MERCHANDISE", "UNIT", "390.00", "650.00"),
    ("PRODUCT", "Café molido 1 lb", "FOOD_AND_BEVERAGES", "POUND", "240.00", "395.00"),
    ("SERVICE", "Mantenimiento de equipos", "MAINTENANCE", "SERVICE", "1500.00", "3500.00"),
    ("SERVICE", "Consultoría (hora)", "CONSULTING", "HOUR", "900.00", "1800.00"),
]
SUPPLIERS = [
    {
        "name": "Distribuidora Sol SRL",
        "taxId": "199000102",
        "supplyType": "PRODUCTS",
        "category": "MATERIALS_AND_SUPPLIES",
        "contactName": "Laura Méndez",
        "phone": "809-555-0201",
        "email": "ventas@sol.sanigest.local",
    },
    {
        "name": "TecnoImport Caribe",
        "taxId": "199000201",
        "supplyType": "PRODUCTS",
        "category": "TECHNOLOGY_EQUIPMENT",
        "contactName": "Rafael Gil",
        "phone": "829-555-0202",
        "email": "ventas@tecnoimport.sanigest.local",
    },
    {
        "name": "Servicios Generales del Este",
        "taxId": "199000307",
        "supplyType": "SERVICES",
        "category": "MAINTENANCE",
        "contactName": "Carmen Báez",
        "phone": "849-555-0203",
        "email": "contacto@generales.sanigest.local",
    },
]
RENT = ("RENT", "Alquiler del local", 35000, 35000)
UTILITIES = [("ELECTRICITY", "Factura de luz", 6500, 9500), ("TELECOM", "Internet y teléfono", 3200, 3200)]
OCCASIONAL = [("TRANSPORT", "Combustible y mensajería", 1500, 4000), ("MAINTENANCE", "Limpieza del local", 2000, 3500)]
BANK = "Banco Popular"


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
        sys.exit(f"No se pudo entrar como administrador de Keycloak ({status}): {data}")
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
            sys.exit(f"No se pudo crear el cliente {CLIENT_ID} ({status}): {data}")
        log(f"Keycloak: cliente {CLIENT_ID} creado")
    people = [(EMAIL, "Usuario", "Demo", "OWNER"), *TEAM, (PLATFORM, "Paula", "Plataforma", None)]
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
            sys.exit(f"No se pudo crear el usuario {email} ({status}): {data}")
        if email == PLATFORM:
            _, created = http("GET", f"{base}/users?email={urllib.parse.quote(email)}&exact=true", token=token)
            _, role = http("GET", f"{base}/roles/PLATFORM_ADMIN", token=token)
            status, data = http(
                "POST", f"{base}/users/{created[0]['id']}/role-mappings/realm", token=token, body=[role]
            )
            if status != 204:
                sys.exit(f"No se pudo dar el rol de plataforma a {email} ({status}): {data}")
        log(f"Keycloak: usuario {email} creado")


class Session:
    """Token de un usuario, renovado al vencer (dura 15 minutos)."""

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
            sys.exit(f"No se pudo iniciar sesión con {self.email} ({status}): {data}")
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
                # El gateway limita las escrituras por usuario (GATEWAY_RATE_LIMIT_WRITES, 60/min por defecto).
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
        raise RuntimeError(f"{method} {path}: sin respuesta válida")

    def all(self, path: str) -> list[dict]:
        items, page = [], 0
        while True:
            data = self.call("GET", f"{path}{'&' if '?' in path else '?'}page={page}&size=100")
            items += data["items"]
            page += 1
            if page >= data["totalPages"]:
                return items


# --- Empresa y catálogo ----------------------------------------------------------------------------------------------


def ensure_company(api: Session) -> int:
    api.call("POST", "/users/me/bootstrap")
    companies = api.call("GET", "/users/me/companies") or []
    mine = next((c for c in companies if c.get("companyName") == COMPANY["name"]), None) or (
        companies[0] if companies else None
    )
    if mine:
        return int(mine["companyId"])
    created = api.call("POST", "/companies", COMPANY)
    log(f"Empresa '{COMPANY['name']}' creada (id {created['id']})")
    return int(created["id"])


def ensure_subscription(api: Session, company: int) -> None:
    """Paga el plan Pro con la tarjeta simulada: la empresa demo no debe quedar en solo lectura."""
    base = f"/companies/{company}/subscription"
    current = api.call("GET", base)
    if not current["paymentsAvailable"] or current["status"] == "ACTIVE":
        return
    checkout = api.call("POST", f"{base}/checkouts", {"plan": "PRO"})
    if checkout["provider"] != "SIMULATED":
        return
    api.call("POST", f"{base}/checkouts/{checkout['checkoutId']}/confirm", {"result": "APPROVED"})
    log("Suscripción Pro pagada con la tarjeta simulada")


def ensure(api: Session, path: str, name_field: str, wanted: list[dict]) -> list[dict]:
    existing = {row[name_field].lower(): row for row in api.all(path)}
    out = []
    for body in wanted:
        row = existing.get(body[name_field].lower())
        if row is None:
            row = api.call("POST", path, body)
            log(f"  + {body[name_field]}")
        out.append(row)
    return out


# --- Documentos ------------------------------------------------------------------------------------------------------


def ensure_accounts(api: Session, base: str) -> dict[str, str]:
    """Id de la cuenta de dinero de cada medio de pago. La primera consulta crea las cajas; el banco lo añade la semilla."""
    path = f"{base}/money-accounts"
    by_name = {a["name"]: a["id"] for a in api.call("GET", path)}
    if BANK not in by_name:
        by_name[BANK] = api.call("POST", path, {"name": BANK, "type": "BANK"})["id"]
    bank = by_name[BANK]
    return {"CASH": by_name["Caja general"], "CARD": by_name["Tarjetas por liquidar"], "TRANSFER": bank, "CHECK": bank}


def seed_day(api: Session, base: str, company: int, day: date, customers, products, suppliers, accounts) -> tuple[int, int]:
    rnd = random.Random(f"{SEED}:{company}:{day.isoformat()}")
    iso = day.isoformat()
    goods = [p for p in products if p["type"] == "PRODUCT"]
    weights = [len(products) - i for i in range(len(products))]
    sales = purchases = 0

    def key(kind: str, n: int) -> uuid.UUID:
        return uuid.uuid5(NS, f"{company}:{iso}:{kind}:{n}")

    def ncf(series: str, n: int) -> str:
        """Comprobante ficticio y estable: tipo (B01, B13) + fecha + orden del día."""
        return f"{series}{day:%y%m%d}{n:02d}"

    def due(days: int = 30) -> str:
        return (day + timedelta(days=days)).isoformat()

    def paid(method: str, kind: str, n: int) -> dict:
        """Medio de pago y cuenta de una operación de contado."""
        reference = {"paymentReference": f"TRX-{key(kind, n).hex[:8].upper()}"} if method == "TRANSFER" else {}
        return {"paymentMethod": method, "paymentAccount": accounts[method], **reference}

    if day.weekday() == 0:  # Reposición los lunes: entra al stock (COMPLETE).
        credit = rnd.random() < 0.5
        lines = [
            {"productId": p["id"], "quantity": str(rnd.randint(10, 40)), "unitCost": p["cost"], "itbisRate": "18.00"}
            for p in rnd.sample(goods, k=min(len(goods), rnd.randint(2, 4)))
        ]
        api.call(
            "POST",
            f"{base}/purchases",
            {
                "type": "PURCHASE",
                "supplierId": rnd.choice(suppliers[:2])["id"],
                "documentDate": iso,
                "receiptType": "CREDITO_FISCAL",
                "ncf": ncf("B01", 0),
                "paymentCondition": "CREDIT" if credit else "CASH",
                **({"dueDate": due()} if credit else paid("TRANSFER", "purchase", 0)),
                "status": "REGISTERED",
                "receptionStatus": "COMPLETE",
                "lines": lines,
            },
            key("purchase", 0),
        )
        purchases += 1
    expenses = ([RENT] if day.day == 1 else []) + (UTILITIES if day.day == 5 else [])
    if rnd.random() < 0.08:
        expenses.append(rnd.choice(OCCASIONAL))
    for n, (category, concept, low, high) in enumerate(expenses):
        api.call(
            "POST",
            f"{base}/purchases",
            {
                "type": "EXPENSE",
                "supplierId": suppliers[2]["id"],
                "documentDate": iso,
                "receiptType": "GASTOS_MENORES",
                "ncf": ncf("B13", n),
                "paymentCondition": "CASH",
                **paid("TRANSFER", "expense", n),
                "status": "REGISTERED",
                "expense": {
                    "category": category,
                    "concept": concept,
                    "amount": f"{rnd.randint(low, high)}.00",
                    "itbisRate": "18.00",
                },
            },
            key("expense", n),
        )
        purchases += 1
    if rnd.random() < 0.03:
        api.call(
            "POST",
            f"{base}/purchases",
            {
                "type": "ASSET",
                "supplierId": suppliers[1]["id"],
                "documentDate": iso,
                "receiptType": "CREDITO_FISCAL",
                "ncf": ncf("B01", 1),
                "paymentCondition": "CASH",
                **paid("TRANSFER", "asset", 0),
                "status": "REGISTERED",
                "assetCategory": "IT_EQUIPMENT",
                "lines": [
                    {
                        "description": "Computadora de escritorio",
                        "quantity": "1",
                        "unitCost": f"{rnd.randint(28, 55)}000.00",
                        "itbisRate": "18.00",
                    }
                ],
            },
            key("asset", 0),
        )
        purchases += 1
    for n in range(rnd.randint(0, 2) if day.weekday() >= 5 else rnd.randint(1, 5)):
        customer = rnd.choice(customers)
        credit = customer["paymentTerm"] != "CASH" and rnd.random() < 0.35
        picked = {p["id"]: p for p in rnd.choices(products, weights=weights, k=rnd.choice([1, 1, 2, 3]))}
        api.call(
            "POST",
            f"{base}/invoices",
            {
                "customerId": customer["id"],
                "receiptType": "CONSUMIDOR_FINAL",
                "issueDate": iso,
                "paymentCondition": "CREDIT" if credit else "CASH",
                **(
                    {"dueDate": due()}
                    if credit
                    else paid("CASH" if fraction(f"sale:{key('invoice', n)}") < 0.6 else "CARD", "invoice", n)
                ),
                "status": "ISSUED",
                "lines": [
                    {
                        "productId": p["id"],
                        "quantity": str(rnd.choice([1, 1, 2, 3])),
                        "unitPrice": p["price"],
                        "itbisRate": "18.00",
                    }
                    for p in picked.values()
                ],
            },
            key("invoice", n),
        )
        sales += 1
    return sales, purchases


# --- Equipo, cobros, pagos y caja -------------------------------------------------------------------------------------


def page_items(data) -> list[dict]:
    return data.get("items", []) if isinstance(data, dict) else (data or [])


def ensure_team(owner: Session, company: int) -> None:
    """Cada usuario del equipo: perfil, invitación del dueño (genera el correo en Mailpit) y aceptación."""
    members = {(m.get("email") or "").lower() for m in owner.all(f"/companies/{company}/members")}
    for email, _, _, role in TEAM:
        if email in members:
            continue
        member = Session(email)
        member.call("POST", "/users/me/bootstrap")
        owner.call("POST", f"/companies/{company}/invitations", {"email": email, "role": role}, ok=(201, 409))
        pending = [i for i in page_items(member.call("GET", "/users/me/invitations")) if int(i["companyId"]) == company]
        if not pending:
            raise RuntimeError(f"{email} no tiene una invitación pendiente de la empresa {company}")
        member.call("POST", f"/invitations/{pending[0]['invitationId']}/accept", {})
        log(f"  + {email} ({role})")


def fraction(text: str) -> float:
    """Número estable en [0, 1) a partir de un id: la misma factura recibe siempre la misma decisión."""
    return uuid.uuid5(NS, text).int % 10_000 / 10_000


def settle(api: Session, base: str, kind: str, today: date, accounts: dict[str, str]) -> int:
    """Cobra (``receivables``) o paga (``payables``) parte de los documentos a crédito, con fechas realistas.

    Cada documento recibe un único pago: ~45 % completo, ~25 % parcial y el resto queda pendiente (algunos vencidos).
    Un pago cuya fecha aún no llega se hace en un arranque posterior.
    """
    id_field, date_field, version_field, path = {
        "receivables": ("invoiceId", "issueDate", "invoiceVersion", "invoices"),
        "payables": ("purchaseId", "documentDate", "purchaseVersion", "purchases"),
    }[kind]
    done = 0
    for row in api.all(f"{base}/{kind}?status=PENDING"):
        doc_id = row[id_field]
        r = fraction(f"{kind}:{doc_id}")
        if r >= 0.7:
            continue
        paid_on = date.fromisoformat(row[date_field]) + timedelta(days=5 + int(fraction(f"day:{doc_id}") * 35))
        if paid_on > today:
            continue
        balance = row["balance"]
        share = Decimal(40 + int(r * 40)) / 100  # parcial: entre 40 % y 70 % del saldo
        amount = balance if r < 0.45 else str((Decimal(balance) * share).quantize(Decimal("0.01")))
        version = api.call("GET", f"{base}/{kind}/{doc_id}")[version_field]
        transfer = fraction(f"method:{doc_id}") < 0.6
        method = "TRANSFER" if transfer else "CHECK" if kind == "payables" else "CASH"
        api.call(
            "POST",
            f"{base}/{path}/{doc_id}/payments",
            {
                "amount": amount,
                "paymentDate": paid_on.isoformat(),
                "method": method,
                "account": accounts[method],
                **({"reference": f"TRX-{doc_id[:8].upper()}"} if transfer or kind == "payables" else {}),
                version_field: version,
            },
            uuid.uuid5(NS, f"pay:{doc_id}"),
            ok=(201, 409),
        )
        done += 1
    return done


def cash_shift(cashier: Session, base: str, today: date, accounts: dict[str, str]) -> str | None:
    """Un turno de caja del día (no se pueden fechar en el pasado): abre, cobra unas facturas y cierra cuadrado."""
    iso = today.isoformat()
    if page_items(cashier.call("GET", f"{base}/cash-sessions?from={iso}&to={iso}&size=1")):
        return None
    session = cashier.call("POST", f"{base}/cash-sessions", {"openingFloat": "2000.00", "durationHours": 8}, uuid.uuid5(NS, f"cash:{iso}"))
    version = session["version"]
    receivables = cashier.all(f"{base}/receivables?status=PENDING")[:3]
    for n, row in enumerate(receivables):
        detail = cashier.call("GET", f"{base}/receivables/{row['invoiceId']}")
        card = n % 2 == 1
        result = cashier.call(
            "POST",
            f"{base}/cash-sessions/{session['id']}/collections",
            {
                "invoiceId": row["invoiceId"],
                "invoiceVersion": detail["invoiceVersion"],
                "sessionVersion": version,
                "tenders": [
                    {
                        "method": "CARD",
                        "account": accounts["CARD"],
                        "amount": row["balance"],
                        "reference": f"{4400 + n}",
                    }
                    if card
                    else {"method": "CASH", "account": accounts["CASH"], "amount": row["balance"]}
                ],
            },
            uuid.uuid5(NS, f"collect:{iso}:{row['invoiceId']}"),
        )
        version = result["session"]["version"]
    current = cashier.call("GET", f"{base}/cash-sessions/{session['id']}")
    cashier.call(
        "POST",
        f"{base}/cash-sessions/{session['id']}/close",
        {"countedCash": current["totals"]["expectedCash"], "notes": None, "version": current["version"]},
        uuid.uuid5(NS, f"close:{iso}"),
    )
    return f"{session.get('number', session['id'])} con {len(receivables)} cobros"


def main() -> None:
    if os.environ.get("DEV_SEED_ENABLED", "true").lower() == "false":
        log("desactivado (DEV_SEED_ENABLED=false)")
        return
    started = time.monotonic()
    ensure_keycloak()
    api = Session()
    company = ensure_company(api)
    ensure_subscription(api, company)
    base = f"/companies/{company}"
    customers = ensure(api, f"{base}/customers", "fullName", CUSTOMERS)
    products = ensure(
        api,
        f"{base}/products",
        "name",
        [
            {
                "type": t,
                "name": n,
                "category": c,
                "unit": u,
                "cost": cost,
                "price": price,
                "taxRate": "18.00",
                "trackInventory": t == "PRODUCT",
                **({"initialStock": "400", "minStock": "20"} if t == "PRODUCT" else {}),
                "status": "ACTIVE",
                "availableForSale": True,
                "availableForPurchase": t == "PRODUCT",
            }
            for t, n, c, u, cost, price in PRODUCTS
        ],
    )
    suppliers = ensure(
        api, f"{base}/suppliers", "name", [{**s, "paymentTerm": "BOTH", "creditTermDays": 30} for s in SUPPLIERS]
    )

    accounts = ensure_accounts(api, base)

    today = date.today()
    start = today - timedelta(days=DAYS)
    latest = api.call("GET", f"{base}/invoices?size=1&sort=-issueDate")["items"]
    if latest:
        start = max(start, date.fromisoformat(latest[0]["issueDate"]))
    sales = purchases = 0
    log(f"Empresa {company}: documentos del {start} al {today}...")
    day = start
    while day <= today:
        s, p = seed_day(api, base, company, day, customers, products, suppliers, accounts)
        sales, purchases = sales + s, purchases + p
        day += timedelta(days=1)
    log(f"Documentos: {sales} facturas y {purchases} compras/gastos enviados")

    log("Equipo:")
    ensure_team(api, company)
    log(f"Cobros registrados: {settle(api, base, 'receivables', today, accounts)}")
    log(f"Pagos a proveedores registrados: {settle(api, base, 'payables', today, accounts)}")
    shift = cash_shift(Session(TEAM[2][0]), base, today, accounts)
    log(f"Caja: {'turno ' + shift if shift else 'el turno de hoy ya existe'}")
    log(
        f"Listo en {time.monotonic() - started:.0f}s. Usuarios (contraseña DEV_SEED_PASSWORD): {EMAIL} (OWNER), "
        + ", ".join(f"{email} ({role})" for email, _, _, role in TEAM)
    )


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as err:
        sys.exit(f"[dev-seed] ERROR: {err}")
