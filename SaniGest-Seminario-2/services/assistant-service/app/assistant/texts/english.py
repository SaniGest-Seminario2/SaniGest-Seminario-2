"""The assistant's texts in English.

Spanish is the reference and lives in its own module (``catalog``, ``help_guide``, ``tools``, ``agent``); its
translation is here, with the Spanish text as the key. ``tests/unit/test_english.py`` fails if any is missing. The tools
and their data stay in Spanish: the model translates them when writing.

The names of screens and buttons are those of the English frontend (``src/shared/i18n/en``).
"""

from app.assistant.texts import help_guide

TEXTS: dict[str, str] = {
    # Topics
    "Resumen del día": "Today’s summary",
    "Ventas": "Sales",
    "Más vendidos y resultado del período": "Best sellers and period results",
    "Proyección y alertas": "Forecast and alerts",
    "Ingresos y egresos": "Income and expenses",
    "Cobros pendientes": "Pending payments",
    "Facturas": "Invoices",
    "Clientes": "Customers",
    "Productos y existencias": "Products and stock",
    "Costos y márgenes": "Costs and margins",
    "Cómo usar SaniGest": "How to use SaniGest",
    # Suggestions
    "¿Qué debo atender hoy?": "What needs my attention today?",
    "¿Cuánto vendimos este mes?": "How much did we sell this month?",
    "¿Vendimos más que el mes pasado?": "Did we sell more than last month?",
    "¿Cuáles fueron las ventas más grandes de este mes?": "What were the largest sales this month?",
    "¿Cuáles son los productos más vendidos?": "What are the best-selling products?",
    "¿Vendimos más de lo que gastamos este mes?": "Did we sell more than we spent this month?",
    "¿Cómo vamos a cerrar el mes?": "How will we close the month?",
    "¿Qué clientes dejaron de comprar?": "Which customers stopped buying?",
    "¿Cuánto entró y salió este mes?": "How much money came in and went out this month?",
    "¿En qué gastamos más este mes?": "What did we spend the most on this month?",
    "¿Qué facturas están vencidas?": "Which invoices are overdue?",
    "¿Cuánto debe un cliente?": "How much does a customer owe?",
    "¿Cuánto debe el cliente ": "How much is owed by the customer ",
    "Buscar una factura": "Find an invoice",
    "Busca la factura FAC-": "Find invoice FAC-",
    "Facturas de un cliente": "A customer’s invoices",
    "¿Qué facturas tiene el cliente ": "Show the invoices of the customer ",
    "Buscar un cliente": "Find a customer",
    "Busca el cliente ": "Find the customer ",
    "¿Qué productos se están agotando?": "Which products are running out?",
    "Precio y existencias de un producto": "A product’s price and stock",
    "¿Qué precio tiene y cuánto queda de ": "What is the price and stock of ",
    "Costo y margen de un producto": "A product’s cost and margin",
    "¿Qué costo y margen tiene ": "What is the cost and margin of ",
    # Links
    "Ver ventas": "View sales",
    "Ver dashboard": "View dashboard",
    "Ver ingresos y egresos": "View income and expenses",
    "Ver facturas": "View invoices",
    "Ver facturas vencidas": "View overdue invoices",
    "Ver cuentas por cobrar": "View accounts receivable",
    "Ver productos": "View products",
    # Answers the model does not write
    "No puedo ayudarte con esa pregunta. Prueba con otra sobre tu negocio.":
        "I can’t help with that question. Try another one about your business.",
    "Tu rol o el plan de tu empresa no incluye esa información. Consúltalo con un administrador.":
        "Your role or your company’s plan doesn’t include that information. Ask an administrator.",
    "No encontré datos para responder esa pregunta.": "I didn’t find any data to answer that question.",
    "Todavía no puedo consultar esa información.": "I can’t look up that information yet.",
    "No puedo darte esa cifra: no la encontré en los datos que puedo consultar para ti. Puede que tu rol no la "
    "incluya. Prueba a preguntarlo de otra forma o revísalo en su pantalla.":
        "I can’t give you that amount: I didn’t find it in the data I can look up for you. Your role may not "
        "include it. Try asking another way or check it on its own screen.",
    "No pude preparar bien la respuesta. Prueba a preguntarlo de otra forma.":
        "I couldn’t prepare the answer properly. Try asking another way.",
}


def _article(question: str, screen: str, text: str) -> tuple[str, str, str]:
    return question, screen, " ".join(text.split())


# By ``help_guide.ARTICLES`` id: question, screen and explanation.
ARTICLES: dict[str, tuple[str, str, str]] = {
    "registrar_cobro": _article("How do I record a payment?", "Accounts receivable", """
        In "Accounts receivable", find the invoice by number or customer and click "Record payment". Enter the amount,
        which can’t exceed the balance, the date and the method. Transfers and checks require a reference. If the
        customer withheld ITBIS or income tax (ISR), enter it there: the amount includes what was withheld, and the
        account receives the rest. If you take cash while your shift is open, that money counts in the cash count. If
        the customer pays at the counter, with several methods or with change, take the payment in "Cash register"."""),
    "abrir_caja": _article("How do I open and close the cash register?", "Cash register", """
        In "Cash register", click "Open register" and enter the opening float and the length of the shift. Each person
        has only one open shift at a time, and the cash sales and payments they take count in it. To collect a pending
        invoice, find it there and click "Take payment". When you finish, use "Count and close" and enter the cash you
        counted."""),
    "crear_factura": _article("How do I create an invoice?", "Invoicing", """
        In "Invoicing", click "+ New invoice". Choose the customer, the tax receipt type and the payment terms, add the
        products or services, and click "Issue invoice", or "Save draft" to finish it later. On credit, the due date is
        required. A draft can be edited; an issued invoice can’t."""),
    "punto_de_venta": _article("How do I sell with a barcode scanner?", "Point of sale", """
        In "Point of sale", scan each item, or type its code or name and press Enter. Choose the payment method and the
        account; for cash, type the amount "Received" to see the change, and click "Charge". A cash invoice is issued to
        "Consumidor final" (the final consumer), unless you choose another customer. Then click "Print receipt", in 80
        or 58 mm. To sell with a discount, use "Invoicing"."""),
    "fiar": _article("How do I sell on credit to a customer?", "Point of sale", """
        In "Point of sale", add the items and click "Sell on credit". Choose the customer, or click "New customer" and
        type their name, check the date they will pay and click "Confirm credit sale". You can’t sell on credit to
        "Consumidor final" (the final consumer). The debt stays in "Accounts receivable". When they pay, in full or in
        part, take the payment in "Cash register"."""),
    "factura_no_se_emite": _article("Why can’t I issue an invoice?", "Invoicing", """
        Common causes: there isn’t enough stock of a product that tracks stock; the tax receipt is a tax credit one and
        the customer has no cédula or RNC on file; the customer or a product is inactive; the issue date is in the
        future; the due date is missing in a credit sale; or the tax receipt range (NCF) ran out or expired. The form
        marks the field with the problem."""),
    "crear_cliente": _article("How do I add a customer?", "New customer", """
        In "Customers", click "+ New customer" and fill in their details. The cédula or RNC can’t be repeated in the
        same company, and it is required to invoice them with a tax credit receipt."""),
    "crear_producto": _article("How do I add a product or service?", "New item", """
        In "Products and services", click "+ New item". Enter the type, name, cost, sale price without ITBIS and the
        ITBIS rate. If you leave the SKU empty, it is generated. With "Track stock" you enter the opening stock and the
        minimum stock, which triggers the low stock alert."""),
    "ajustar_existencias": _article("How do I correct the stock or do a stock count?", "Stock count", """
        For several products, in "Products and services" click "Stock count", type how many there are of each one and
        click "Record count". The ones you leave empty don’t change. For a single one, open its page, go to "Inventory"
        and click "Adjust stock": it asks for the reason and an explanation. If someone sells or buys the product while
        you count, SaniGest asks you to count it again. The change is kept in the "History" of the product."""),
    "registrar_movimiento": _article("How do I record income or an expense by hand?", "Income and expenses", """
        In "Income and expenses", click "+ New transaction". Choose income, expense or internal transfer and enter the
        date, description, account and amount. Invoice payments and payments to suppliers appear on their own: don’t
        record them by hand. A recorded transaction can’t be edited: if you made a mistake, open its details, click
        "Void" and record another one. In the details you can also attach its document (PDF or image)."""),
    "invitar_usuario": _article("How do I invite a user to the company?", "Company and team", """
        In "Company and team", on the "Invitations" tab, click "+ Invite user", type their email, choose the role and
        click "Send invitation". You can also resend or revoke it there."""),
    "cambiar_rol": _article("How do I change a user’s role?", "Company and team", """
        In "Company and team", in the list of the company’s users, open the person’s actions and choose
        "Change role"."""),
}
# The guide's questions are also suggestions.
TEXTS |= {article.question: ARTICLES[article.id][0] for article in help_guide.ARTICLES if article.id in ARTICLES}


def translate(text: str, english: bool) -> str:
    """A fixed text, or «Ver » plus a proper name (an invoice, a customer or a product)."""
    if not english:
        return text
    if text in TEXTS:
        return TEXTS[text]
    return f"View {text.removeprefix('Ver ')}" if text.startswith("Ver ") else text


def help_article(article: help_guide.Article, english: bool) -> tuple[str, str, str]:
    """An article's question, screen and explanation."""
    return ARTICLES[article.id] if english else (article.question, article.screen, article.text)
