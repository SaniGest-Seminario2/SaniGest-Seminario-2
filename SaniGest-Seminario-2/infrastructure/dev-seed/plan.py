"""The sample company's business: what happens each day, with no network or database.

Everything comes from the start date and a randomness fixed per day, so repeating the plan always gives the same result.
``seed.py`` records it through the API. The figures match each other: what is sold is what was bought, from whoever sells it;
cash and cards are deposited; and taxes are withheld and paid on their dates.
"""

from __future__ import annotations

import random
import uuid
from calendar import monthrange
from dataclasses import dataclass, field
from datetime import date, timedelta
from decimal import ROUND_HALF_UP, Decimal

NS = uuid.UUID("0b9d7f52-3c43-4a7e-8f0e-5d1f2a6c9e01")
CENT = Decimal("0.01")


def round_money(value) -> Decimal:
    return Decimal(value).quantize(CENT, ROUND_HALF_UP)


def make_rnc(number: int) -> str:
    """Fake RNC with a valid check digit."""
    base = f"199{number:05d}"
    rest = sum(int(digit) * weight for digit, weight in zip(base, (7, 9, 8, 6, 5, 4, 3, 2), strict=True)) % 11
    return base + str(2 if rest == 0 else 1 if rest == 1 else 11 - rest)


def make_cedula(number: int) -> str:
    """Fake national ID with a valid check digit."""
    base = f"999{number:07d}"
    digits = (int(digit) * (1 + index % 2) for index, digit in enumerate(base))
    return base + str(-sum(digit - 9 if digit > 9 else digit for digit in digits) % 10)


def add_months(day: date, months: int) -> date:
    """First day of the month that is ``months`` months later."""
    index = day.year * 12 + day.month - 1 + months
    return date(index // 12, index % 12 + 1, 1)


# --- Customers, suppliers and items ----------------------------------------------------------------------------------


def _company(name, number, category, municipality, address, phone, mail, province="Santo Domingo"):
    return {
        "customerType": "LEGAL_ENTITY", "fullName": name, "taxId": make_rnc(number), "fiscalReceiptType": "TAX_CREDIT",
        "paymentTerm": "BOTH", "category": category, "primaryPhone": phone, "email": f"{mail}.sanigest.local",
        "address": address, "province": province, "municipality": municipality,
    }  # fmt: skip


def _person(name, number, term, category, municipality, address, phone, mail):
    return {
        "customerType": "INDIVIDUAL", "fullName": name, **({"taxId": make_cedula(number)} if number else {}),
        "fiscalReceiptType": "FINAL_CONSUMER", "paymentTerm": term, "category": category, "primaryPhone": phone,
        "email": f"{mail}@clientes.sanigest.local", "address": address, "province": "Santo Domingo", "municipality": municipality,
    }  # fmt: skip


CUSTOMERS = {
    "duarte": _company("Comercial Duarte SRL", 101, "WHOLESALE", "Santo Domingo Norte", "Av. Hermanas Mirabal 45", "809-555-0103", "compras@duarte"),
    "clinica": _company("Clínica San Rafael SRL", 102, "CORPORATE", "Santo Domingo Este", "Av. España 12", "809-555-0104", "administracion@sanrafael"),
    "colegio": _company("Colegio Nuevo Horizonte SRL", 103, "CORPORATE", "Santo Domingo Oeste", "Calle Duarte 88", "809-555-0106", "compras@nuevohorizonte"),
    "hotel": _company("Hotel Brisas del Mar SRL", 104, "CORPORATE", "Boca Chica", "Autopista Las Américas km 30", "809-555-0107", "suministros@brisas"),
    "constructora": _company("Constructora Peravia SRL", 105, "REGULAR", "Baní", "Calle Mella 21", "809-555-0108", "pagos@peravia", "Peravia"),
    "maria": _person("María Fernández", 201, "BOTH", "FREQUENT", "Santo Domingo Este", "Calle Costa Rica 7", "809-555-0101", "maria.fernandez"),
    "luis": _person("Luis Castillo", 202, "BOTH", "REGULAR", "Santo Domingo Este", "Av. Venezuela 60", "829-555-0109", "luis.castillo"),
    "jose": _person("José Ramírez", None, "CASH", "REGULAR", "Santo Domingo Norte", "Calle 5 núm. 14", "829-555-0102", "jose.ramirez"),
    "ana": _person("Ana Martínez", None, "CASH", "REGULAR", "Santo Domingo Este", "Calle Puerto Rico 33", "849-555-0105", "ana.martinez"),
    "contado": {"customerType": "INDIVIDUAL", "fullName": "Cliente de contado", "paymentTerm": "CASH", "category": "REGULAR",
                "fiscalReceiptType": "FINAL_CONSUMER", "notes": "Ventas de mostrador sin datos del cliente."},
}  # fmt: skip
CUSTOMER_WEIGHTS = {
    "duarte": 14, "clinica": 11, "colegio": 9, "hotel": 9, "constructora": 6, "maria": 9, "luis": 7, "jose": 9, "ana": 9, "contado": 17,
}  # fmt: skip


def _supplier(name, tax_id, supply, category, contact, phone, mail, address, term="CASH"):
    return {
        "name": name, "taxId": tax_id, "supplyType": supply, "category": category, "contactName": contact, "phone": phone,
        "email": f"{mail}.sanigest.local", "address": address, "paymentTerm": term, **({} if term == "CASH" else {"creditTermDays": 30}),
    }  # fmt: skip


SUPPLIERS = {
    "sol": _supplier("Distribuidora Sol SRL", make_rnc(301), "PRODUCTS", "MATERIALS_AND_SUPPLIES", "Laura Méndez", "809-555-0201", "ventas@sol", "Av. Máximo Gómez 210, Santo Domingo", "BOTH"),
    "tecno": _supplier("TecnoImport Caribe SRL", make_rnc(302), "PRODUCTS", "TECHNOLOGY_EQUIPMENT", "Rafael Gil", "829-555-0202", "ventas@tecnoimport", "Av. 27 de Febrero 400, Santo Domingo", "BOTH"),
    "muebles": _supplier("Muebles Ozama SRL", make_rnc(303), "PRODUCTS", "MERCHANDISE", "Patricia Rosario", "809-555-0204", "pedidos@ozama", "Av. Venezuela 15, Santo Domingo Este", "BOTH"),
    "quimicos": _supplier("Químicos del Cibao SRL", make_rnc(304), "PRODUCTS", "MERCHANDISE", "Manuel Tavárez", "809-555-0205", "ventas@quimicos", "Autopista Duarte km 6, Santiago"),
    "cafe": _supplier("Café Loma Alta SRL", make_rnc(305), "PRODUCTS", "FOOD_AND_BEVERAGES", "Elena Suero", "809-555-0206", "ventas@lomaalta", "Calle Principal 3, Jarabacoa"),
    "local": _supplier("Rafael Antonio Peña", make_cedula(306), "SERVICES", "OTHER", "Rafael Peña", "809-555-0207", "alquiler@pena", "Av. San Vicente de Paúl 98, Santo Domingo Este"),
    "contadora": _supplier("Marisol Guerrero", make_cedula(307), "SERVICES", "PROFESSIONAL_SERVICES", "Marisol Guerrero", "829-555-0208", "contacto@guerrero", "Calle El Conde 55, Santo Domingo"),
    "luz": _supplier("Eléctrica Capital SA", make_rnc(308), "SERVICES", "OTHER", "Servicio al cliente", "809-555-0209", "servicio@electrica", "Av. Sabana Larga 1, Santo Domingo Este"),
    "telefono": _supplier("TeleRed Dominicana SRL", make_rnc(309), "SERVICES", "OTHER", "Servicio al cliente", "809-555-0210", "empresas@telered", "Av. Lope de Vega 30, Santo Domingo"),
    "seguridad": _supplier("Vigilantes del Este SRL", make_rnc(310), "SERVICES", "OTHER", "Ramón Ortiz", "809-555-0211", "operaciones@vigilantes", "Calle Presidente Vásquez 9, Santo Domingo Este"),
    "limpieza": _supplier("Servicios Generales del Este SRL", make_rnc(311), "SERVICES", "MAINTENANCE", "Carmen Báez", "849-555-0203", "contacto@generales", "Calle Bonaire 120, Santo Domingo Este"),
    "combustible": _supplier("Estación Los Mina SRL", make_rnc(312), "PRODUCTS", "OTHER", "Pedro Almonte", "809-555-0212", "caja@losmina", "Av. San Vicente de Paúl 40, Santo Domingo Este"),
    "imprenta": _supplier("Imprenta Bella Vista SRL", make_rnc(313), "SERVICES", "PROFESSIONAL_SERVICES", "Julio Cabrera", "809-555-0213", "trabajos@bellavista", "Av. Sarasota 18, Santo Domingo", "CREDIT"),
    "lacteos": _supplier("Lácteos Valle Verde SRL", make_rnc(314), "PRODUCTS", "FOOD_AND_BEVERAGES", "Miguel Santana", "809-555-0214", "pedidos@valleverde", "Km 12 Autopista Duarte, Santo Domingo Oeste"),
}  # fmt: skip
# The others invoice with traditional receipts.
ELECTRONIC_SUPPLIERS = {"sol", "tecno", "muebles", "quimicos", "cafe", "luz", "telefono", "imprenta"}


@dataclass(frozen=True)
class Item:
    type: str
    name: str
    category: str
    unit: str
    cost: Decimal
    price: Decimal
    rate: int
    """0 = exento."""
    supplier: str | None
    weight: int
    """Frecuencia en las ventas."""
    retail: tuple[int, int]
    wholesale: tuple[int, int]
    stock: int = 0
    """Existencias al empezar, y hasta donde se repone."""
    minimum: int = 0
    location: str = ""


def _goods(name, category, unit, cost, price, rate, supplier, weight, retail, wholesale, stock, minimum, location):
    return Item("PRODUCT", name, category, unit, round_money(cost), round_money(price), rate, supplier, weight, retail, wholesale, stock, minimum, location)


def _service(name, category, unit, cost, price, weight, retail, wholesale):
    return Item("SERVICE", name, category, unit, round_money(cost), round_money(price), 18, None, weight, retail, wholesale)


ITEMS = {
    "resma": _goods("Resma de papel carta", "OFFICE_SUPPLIES", "PACKAGE", 210, 325, 18, "sol", 20, (1, 4), (10, 40), 320, 100, "Pasillo A"),
    "folder": _goods("Caja de folders 8½ x 11", "OFFICE_SUPPLIES", "BOX", 290, 450, 18, "sol", 12, (1, 2), (4, 14), 110, 35, "Pasillo A"),
    "libro": _goods("Libro de contabilidad básica", "OTHER", "UNIT", 520, 780, 0, "sol", 5, (1, 1), (3, 10), 50, 15, "Pasillo A"),
    "toner": _goods("Tóner láser negro", "TECHNOLOGY", "UNIT", 1650, 2450, 18, "tecno", 14, (1, 1), (2, 6), 60, 18, "Pasillo B"),
    "hdmi": _goods("Cable HDMI 2 m", "TECHNOLOGY", "UNIT", 260, 480, 18, "tecno", 10, (1, 2), (2, 8), 70, 20, "Pasillo B"),
    "silla": _goods("Silla ejecutiva", "OTHER", "UNIT", 5900, 8950, 18, "muebles", 4, (1, 1), (1, 3), 16, 5, "Exhibición"),
    "desinfectante": _goods("Desinfectante 1 galón", "MERCHANDISE", "UNIT", 390, 650, 18, "quimicos", 11, (1, 3), (4, 16), 120, 35, "Pasillo C"),
    "cafe": _goods("Café molido 1 lb", "FOOD_AND_BEVERAGES", "POUND", 240, 395, 16, "cafe", 12, (1, 3), (5, 20), 140, 40, "Pasillo C"),
    "mantenimiento": _service("Mantenimiento de equipos", "MAINTENANCE", "SERVICE", 1500, 3500, 7, (1, 1), (1, 3)),
    "consultoria": _service("Consultoría (hora)", "CONSULTING", "HOUR", 900, 1800, 5, (1, 2), (2, 6)),
}  # fmt: skip

CLASSIFICATION = {
    "resma": ("Papel", "Norma"), "folder": ("Archivo", "Pendaflex"), "toner": ("Impresión", "HP"), "hdmi": ("Accesorios", "Ugreen"),
    "desinfectante": ("Limpieza", "Mistolín"), "cafe": ("Café", "Santo Domingo"), "yogur": ("Lácteos", "Rica"), "leche": ("Lácteos", "Rica"),
    "laptop": ("Portátiles", "Dell"),
}  # fmt: skip
"""The company's own subcategory, inside the item's category, and its brand. The other items only have a category."""

BRANCH = {"code": "ALM-02", "name": "Sucursal Naco", "address": "Av. Tiradentes 25, Santo Domingo"}
"""Second warehouse, with units of its own: the daily sales and purchases use the main one, and their plan counts on its stock."""
BRANCH_STOCK = {"resma": 25, "folder": 8, "toner": 4, "silla": 1, "cafe": 10}
TRANSFERS = [("resma", 5, True), ("cafe", 4, False)]
"""From the branch to the main warehouse, which only gains units: product, units, and whether they have arrived."""
LOT_ITEMS = {
    "yogur": _goods("Yogur de fresa 1 L", "FOOD_AND_BEVERAGES", "UNIT", 95, 150, 18, "lacteos", 0, (0, 0), (0, 0), 0, 20, "Nevera"),
    "leche": _goods("Leche entera 1 L", "FOOD_AND_BEVERAGES", "UNIT", 62, 85, 0, "lacteos", 0, (0, 0), (0, 0), 0, 20, "Nevera"),
}
"""Products controlled by lot. The daily plan does not know them: theirs is only what was counted of each lot."""
LOTS = {
    "yogur": [("YF-101", -2, 4), ("YF-108", 5, 18), ("YF-115", 12, 24), ("YF-130", 27, 30)],
    "leche": [("LE-0440", 21, 24), ("LE-0452", 75, 48)],
}
"""Lot, days until it expires, and units: one expired, and one for each of the warnings of 7, 15 and 30 days."""
SERIAL_ITEMS = {
    "laptop": _goods("Laptop empresarial 14\"", "TECHNOLOGY", "UNIT", 38500, 52900, 18, "tecno", 0, (0, 0), (0, 0), 0, 2, "Vitrina"),
}
"""Products controlled by serial number, outside the daily plan too: one purchase brings them and one sale takes some."""
SERIALS = {"laptop": ["LT14-24A001", "LT14-24A002", "LT14-24A003", "LT14-24A004", "LT14-24A005"]}
SERIALS_SOLD = {"laptop": ["LT14-24A001", "LT14-24A002"]}
SERIALS_CUSTOMER = "hotel"
WARRANTY_MONTHS = 12
VARIANT_ITEMS = {
    "camiseta": _goods("Camiseta con logo", "MERCHANDISE", "UNIT", 280, 550, 18, "sol", 0, (0, 0), (0, 0), 0, 5, ""),
}
"""Parents of variants, outside the daily plan too: they have neither stock nor sales of their own."""
VARIANT_ATTRIBUTES = {"camiseta": {"Talla": ["S", "M", "L"], "Color": ["Blanco", "Azul"]}}
VARIANT_STOCK = {"camiseta": {("S", "Blanco"): 8, ("S", "Azul"): 6, ("M", "Blanco"): 15, ("M", "Azul"): 12, ("L", "Blanco"): 10, ("L", "Azul"): 3}}
"""Opening stock of each combination: the last one is below its minimum."""
PRICE_LISTS = {
    "Mayoristas": {"customerCategories": ["WHOLESALE"], "items": {"camiseta": [("-10.00", "1"), ("-15.00", "50")], "laptop": [("-5.00", "5")]}},
    "Corporativos": {"customerCategories": ["CORPORATE"], "items": {"laptop": [("-10.00", "10")]}},
}
"""Prices by category of customer: percentage and from what quantity. Only of items outside the daily plan, whose sales have the catalog's price."""
REVALUATION = ("desinfectante", "372.50", "El suplidor bajó el precio de lista")
"""Product, what each unit is worth from then on, and the reason: the Kardex shows it as a row that moves no units."""


# --- What happens each day -------------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Line:
    item: str
    quantity: int
    discount: int = 0

    @property
    def net(self) -> Decimal:
        subtotal = ITEMS[self.item].price * self.quantity
        return subtotal - round_money(subtotal * self.discount / 100)

    @property
    def itbis(self) -> Decimal:
        return round_money(self.net * ITEMS[self.item].rate / 100)


@dataclass(frozen=True)
class Sale:
    key: uuid.UUID
    day: date
    customer: str
    lines: tuple[Line, ...]
    method: str | None
    """Medio de pago, o ``None`` a crédito."""

    @property
    def tax_credit(self) -> bool:
        return CUSTOMERS[self.customer]["fiscalReceiptType"] == "TAX_CREDIT"

    @property
    def total(self) -> Decimal:
        return sum((line.net + line.itbis for line in self.lines), Decimal(0))


@dataclass(frozen=True)
class Purchase:
    """Purchase, expense or asset. ``method`` is ``None`` on credit."""

    key: uuid.UUID
    day: date
    type: str
    supplier: str
    ncf: str
    method: str | None
    account: str = "BANK"
    items: tuple[tuple[str, int], ...] = ()
    concept: str = ""
    category: str = ""
    amount: Decimal = Decimal(0)
    rate: int = 0
    quantity: int = 1
    shared: bool = False
    """Sirve para ventas gravadas y exentas: su ITBIS es proporcional."""
    telecom: bool = False
    withholding: dict | None = None


@dataclass(frozen=True)
class Settlement:
    """Collection of a sale or payment of a purchase. ``part`` is ``None`` if it settles everything outstanding."""

    key: uuid.UUID
    document: Sale | Purchase
    method: str
    part: Decimal | None = None
    itbis_withheld: Decimal = Decimal(0)
    expected: Decimal = Decimal(0)
    """Lo que se espera mover, para saber cuánto efectivo se deposita."""


@dataclass(frozen=True)
class SupplierReturn:
    key: uuid.UUID
    purchase: Purchase
    item: str
    quantity: int
    ncf: str


@dataclass(frozen=True)
class Movement:
    key: uuid.UUID
    type: str
    concept: str
    amount: Decimal
    account: str
    category: str = ""
    destination: str = ""
    party: str = ""
    tax_type: str = ""


@dataclass
class Day:
    date: date
    purchases: list[Purchase] = field(default_factory=list)
    returns: list[SupplierReturn] = field(default_factory=list)
    sales: list[Sale] = field(default_factory=list)
    collections: list[Settlement] = field(default_factory=list)
    payments: list[Settlement] = field(default_factory=list)
    movements: list[Movement] = field(default_factory=list)
    itbis_month: date | None = None
    """Mes cuyo ITBIS se paga hoy: el importe sale del IT-1."""


OWNER = "Ramón Santana"
RENT = Decimal(35000)
FEES = Decimal(12000)
PAYROLL = Decimal(48000)
CARD_FEE = Decimal("0.025")
ISR_RATE = Decimal("0.15")


class Business:
    """Replays the history from ``start`` (first day of a month). Invoices with e-CF from ``electronic_from``."""

    def __init__(self, company: int, start: date, seed: int = 11) -> None:
        self.company = company
        self.start = start
        self.seed = seed
        self.electronic_from = add_months(start, 3)
        self.stock = {name: item.stock for name, item in ITEMS.items() if item.type == "PRODUCT"}
        self.cash = self.cards = self.settled = self.petty = Decimal(0)
        self.due: dict[date, list[Settlement]] = {}

    def build_days(self, until: date) -> list[Day]:
        return [self._day(self.start + timedelta(days=offset)) for offset in range((until - self.start).days + 1)]

    def make_key(self, *parts) -> uuid.UUID:
        return uuid.uuid5(NS, ":".join(str(part) for part in ("v2", self.company, *parts)))

    def _day(self, day: date) -> Day:
        random_source = random.Random(f"{self.seed}:{day.isoformat()}")
        plan = Day(day)
        if day.weekday() == 0:
            self._restock(plan, random_source)
        self._expenses(plan, random_source)
        self._sales(plan, random_source)
        for settlement in self.due.pop(day, []):
            (plan.collections if isinstance(settlement.document, Sale) else plan.payments).append(settlement)
            self.cash += settlement.expected if settlement.method == "CASH" else 0
        self._money(plan)
        return plan

    def make_ncf(self, supplier: str, day: date, order: int = 0, kind: str = "INVOICE") -> str:
        """Supplier's receipt: it increases with the date and does not repeat."""
        number = (list(SUPPLIERS).index(supplier) + 1) * 100_000 + (day - date(2025, 1, 1)).days * 10 + order
        if supplier in ELECTRONIC_SUPPLIERS:
            return f"{'E31' if kind == 'INVOICE' else 'E34'}{number:010d}"
        return f"{'B01' if kind == 'INVOICE' else 'B04'}{number:08d}"

    def _later(self, day: date, days: int, settlement: Settlement) -> None:
        when = day + timedelta(days=days)
        when += timedelta(days=1 if when.weekday() == 6 else 0)
        self.due.setdefault(when, []).append(settlement)

    def _restock(self, plan: Day, random_source: random.Random) -> None:
        for supplier in ("sol", "tecno", "muebles", "quimicos", "cafe"):
            low = [item_name for item_name, item in ITEMS.items() if item.supplier == supplier and self.stock[item_name] < item.stock * 0.55]
            if not low:
                continue
            items = tuple((item_name, -(-(ITEMS[item_name].stock - self.stock[item_name]) // 5) * 5) for item_name in low)
            credit = SUPPLIERS[supplier]["paymentTerm"] != "CASH"
            purchase = Purchase(self.make_key(plan.date, "purchase", supplier), plan.date, "PURCHASE", supplier, self.make_ncf(supplier, plan.date),
                                None if credit else "TRANSFER", items=items)  # fmt: skip
            plan.purchases.append(purchase)
            for name, quantity in items:
                self.stock[name] += quantity
            if credit:
                self._pay_later(purchase, random_source)
            if supplier == "sol" and "resma" in low and plan.date.month % 2 == 0 and plan.date.day <= 7:
                plan.returns.append(SupplierReturn(self.make_key(plan.date, "return"), purchase, "resma", 6, self.make_ncf(supplier, plan.date, 5, "NOTE")))
                self.stock["resma"] -= 6

    def _pay_later(self, purchase: Purchase, random_source: random.Random) -> None:
        method = random_source.choice(["TRANSFER", "TRANSFER", "CHECK"])
        if random_source.random() < 0.25:
            amount = sum((ITEMS[name].cost * quantity for name, quantity in purchase.items), purchase.amount * purchase.quantity)
            self._later(purchase.day, 15, Settlement(self.make_key(purchase.key, "pay", 1), purchase, method, round_money(amount / 2)))
            self._later(purchase.day, 38, Settlement(self.make_key(purchase.key, "pay", 2), purchase, method))
        else:
            self._later(purchase.day, random_source.randint(22, 34), Settlement(self.make_key(purchase.key, "pay", 1), purchase, method))

    def _expenses(self, plan: Day, random_source: random.Random) -> None:
        day, number = plan.date, (plan.date - self.start).days

        def add_expense(supplier: str, concept: str, category: str, amount, rate: int, method: str | None = "TRANSFER", **rest) -> Purchase:
            purchase = Purchase(self.make_key(day, "expense", supplier), day, rest.pop("type", "EXPENSE"), supplier, self.make_ncf(supplier, day), method,
                                concept=concept, category=category, amount=Decimal(amount), rate=rate, **rest)  # fmt: skip
            plan.purchases.append(purchase)
            return purchase

        month = f"{MONTHS[day.month - 1]} de {day.year}"
        if day.day == 1:
            add_expense("local", f"Alquiler del local, {month}", "RENT", RENT, 18, shared=True, withholding=_withhold("ISR_RENT", "ITBIS_INDIVIDUAL", RENT))
        if day.day == 3:
            add_expense("telefono", f"Internet y teléfono, {month}", "TELECOM", 3500, 18, shared=True, telecom=True)
        if day.day == 5:
            add_expense("luz", f"Energía eléctrica, {month}", "ELECTRICITY", random_source.randint(70, 95) * 100, 0)
        if day.day == 8:
            add_expense("contadora", f"Honorarios de contabilidad, {month}", "PROFESSIONAL_SERVICES", FEES, 18, shared=True,
                  withholding=_withhold("ISR_FEES", "ITBIS_INDIVIDUAL", FEES))  # fmt: skip
        if day.day == 12:
            add_expense("seguridad", f"Vigilancia del local, {month}", "OTHER", 15000, 18, shared=True, withholding=_withhold(None, "ITBIS_SECURITY", Decimal(15000)))
        if day.day == 25:
            add_expense("limpieza", f"Limpieza del local, {month}", "MAINTENANCE", 6500, 18, shared=True)
        if day.day == 22 and day.month % 2:
            self._pay_later(add_expense("imprenta", "Volantes y letreros de temporada", "ADVERTISING", 9500, 18, None), random_source)
        if day.weekday() == 4:
            fuel = add_expense("combustible", "Combustible para entregas", "TRANSPORT", random_source.randint(9, 15) * 100, 0, "CASH", account="PETTY")
            self.petty += fuel.amount
        if number == 9:
            self._pay_later(add_expense("tecno", "Computadora de escritorio", "IT_EQUIPMENT", 32500, 18, None, type="ASSET", quantity=2), random_source)
        if number == 44:
            add_expense("muebles", "Estantería metálica", "FURNITURE", 18500, 18, type="ASSET")

    def _sales(self, plan: Day, random_source: random.Random) -> None:
        weekday = plan.date.weekday()
        for index in range(0 if weekday == 6 else random_source.randint(2, 3) if weekday == 5 else random_source.randint(3, 5)):
            customer = random_source.choices(list(CUSTOMER_WEIGHTS), list(CUSTOMER_WEIGHTS.values()))[0]
            body = CUSTOMERS[customer]
            company = body["customerType"] == "LEGAL_ENTITY"
            lines = []
            for name in dict.fromkeys(random_source.choices(list(ITEMS), [item.weight for item in ITEMS.values()], k=random_source.choice([1, 2, 2, 3]))):
                quantity = random_source.randint(*(ITEMS[name].wholesale if company else ITEMS[name].retail))
                quantity = min(quantity, self.stock.get(name, quantity))
                if quantity:
                    lines.append(Line(name, quantity, 5 if body["category"] == "WHOLESALE" else 0))
            if not lines:
                continue
            for line in lines:
                if line.item in self.stock:
                    self.stock[line.item] -= line.quantity
            credit = body["paymentTerm"] != "CASH" and random_source.random() < (0.65 if company else 0.25)
            method = None if credit else random_source.choice(["TRANSFER", "TRANSFER", "CARD"] if company else ["CASH", "CASH", "CARD"])
            sale = Sale(self.make_key(plan.date, "sale", index), plan.date, customer, tuple(lines), method)
            plan.sales.append(sale)
            if credit:
                self._collect_later(sale, random_source)
            self.cash += sale.total if method == "CASH" else 0
            self.cards += sale.total if method == "CARD" else 0

    def _collect_later(self, sale: Sale, random_source: random.Random) -> None:
        method = random_source.choice(["TRANSFER", "TRANSFER", "CHECK"]) if sale.tax_credit else "CASH"
        roll = random_source.random()
        if sale.customer == "constructora" and roll < 0.6:
            return  # Bad payer: leaves overdue receivables.

        def schedule_collection(days: int, parts: int = 1, expected: Decimal = sale.total, **rest) -> None:
            rest["expected"] = expected
            self._later(sale.day, days, Settlement(self.make_key(sale.key, "collect", parts), sale, method, **rest))

        # Norma 02-05: a corporation withholds 30% of the ITBIS on professional services, unless invoiced with e-CF.
        fees = sum((line.itbis for line in sale.lines if line.item == "consultoria"), Decimal(0))
        if fees and sale.tax_credit and sale.day < self.electronic_from:
            schedule_collection(random_source.randint(8, 25), itbis_withheld=round_money(fees * 3 / 10))
        elif roll < 0.7:
            schedule_collection(random_source.randint(8, 32))
        elif roll < 0.88:
            half = round_money(sale.total / 2)
            schedule_collection(random_source.randint(12, 25), part=half, expected=half)
            schedule_collection(random_source.randint(36, 50), 2, expected=sale.total - half)
        else:
            schedule_collection(random_source.randint(40, 65))

    def _money(self, plan: Day) -> None:
        day = plan.date

        def add_movement(name: str, kind: str, concept: str, amount, account: str, **rest) -> None:
            if amount > 0:
                plan.movements.append(Movement(self.make_key(day, "move", name), kind, concept, round_money(amount), account, **rest))

        if day.weekday() == 5:  # What was sold in cash is deposited, without the coins.
            deposit = self.cash // 100 * 100
            add_movement("deposit", "INTERNAL_TRANSFER", "Depósito de ventas en efectivo", deposit, "CASH", destination="BANK")
            self.cash -= deposit
        if day.weekday() == 6:
            self.settled = self.cards
        if day.weekday() == 0 and day > self.start and self.settled:
            add_movement("cards", "INTERNAL_TRANSFER", "Liquidación de tarjetas de la semana", self.settled, "CARD", destination="BANK")
            add_movement("card-fee", "EXPENSE", "Comisión por ventas con tarjeta", self.settled * CARD_FEE, "BANK", category="BANK_FEES", party="Banco Popular")
            self.cards -= self.settled
        if day.day in (1, 16) and day > self.start:
            add_movement("petty", "INTERNAL_TRANSFER", "Reposición de caja chica", self.petty, "BANK", destination="PETTY")
            self.petty = Decimal(0)
        last = monthrange(day.year, day.month)[1]
        if day.day in (15, last):
            half = "Primera" if day.day == 15 else "Segunda"
            add_movement("payroll", "EXPENSE", f"{half} quincena de {MONTHS[day.month - 1]}", PAYROLL, "BANK", category="OTHER_EXPENSE", party="Personal")
        if day.day == last:
            add_movement("bank-fee", "EXPENSE", "Cargo por manejo de cuenta", Decimal(350), "BANK", category="BANK_FEES", party="Banco Popular")
            add_movement("owner", "EXPENSE", "Retiro mensual del socio", Decimal(30000), "BANK", category="OWNER_WITHDRAWAL", party=OWNER)
        previous = add_months(day, -1)
        if previous >= self.start:
            if day.day == 10:
                add_movement("ir17", "EXPENSE", f"IR-17 de {MONTHS[previous.month - 1]}: ISR retenido", (RENT + FEES) * ISR_RATE, "BANK", category="TAX_PAYMENT", party="DGII", tax_type="IR17")
            if day.day == 20:
                plan.itbis_month = previous


def _withhold(isr: str | None, itbis: str, base: Decimal) -> dict:
    itbis_base = str(round_money(base * 18 / 100))
    return {**({"isrConcept": isr, "isrBase": str(round_money(base))} if isr else {}), "itbisConcept": itbis, "itbisBase": itbis_base}


MONTHS = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"]
