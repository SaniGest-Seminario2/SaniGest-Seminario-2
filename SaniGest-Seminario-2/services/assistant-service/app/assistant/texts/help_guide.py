"""Short user guide. Each article requires the permissions of the action it explains: what cannot be done is not
taught.

The names of screens and buttons are the frontend's: when changing them there, update them here and in
``english.py``.
"""

from dataclasses import dataclass

from app.security.access import Access


@dataclass(frozen=True)
class Article:
    id: str
    question: str
    permissions: frozenset[str]
    path: str
    screen: str
    text: str


def _article(id: str, question: str, permissions: set[str], path: str, screen: str, text: str) -> Article:
    return Article(id, question, frozenset(permissions), path, screen, " ".join(text.split()))


ARTICLES: tuple[Article, ...] = (
    _article("registrar_cobro", "¿Cómo registro un cobro?", {"PAYMENTS_CREATE", "RECEIVABLES_READ"},
             "/receivables", "Cuentas por cobrar", """
        En "Cuentas por cobrar" busca la factura por número o cliente y pulsa "Registrar cobro". Indica el monto, que
        no puede superar el saldo, la fecha y el método. Transferencia y cheque exigen una referencia. Si el
        cliente retuvo ITBIS o ISR, indícalo ahí: el monto incluye lo retenido y a la cuenta entra el
        resto. Si cobras en efectivo con tu turno de caja abierto, ese dinero cuenta en el arqueo. Si el cliente paga en
        el mostrador, con varios medios o con cambio, cobra desde "Caja"."""),
    _article("abrir_caja", "¿Cómo abro y cierro la caja?", {"PAYMENTS_CREATE", "RECEIVABLES_READ"},
             "/cash", "Caja", """
        En "Caja" pulsa "Abrir caja" e introduce el fondo inicial y la duración del turno. Cada persona
        tiene un solo turno abierto a la vez, y las ventas y cobros en efectivo que haga cuentan en él. Para cobrar una
        factura pendiente, búscala ahí y pulsa "Cobrar". Al terminar, usa "Arqueo y cierre" e introduce el efectivo
        contado."""),
    _article("crear_factura", "¿Cómo creo una factura?", {"INVOICES_CREATE", "CUSTOMERS_READ", "PRODUCTS_READ"},
             "/invoices", "Facturación", """
        En "Facturación" pulsa "+ Nueva factura". Elige el cliente, el tipo de comprobante y la condición de pago,
        agrega los productos o servicios, y pulsa "Emitir factura", o "Guardar borrador" para terminarla después.
        A crédito es obligatoria la fecha de vencimiento. Un borrador se puede editar; una factura emitida, no."""),
    _article("punto_de_venta", "¿Cómo vendo con el lector de código de barras?",
             {"INVOICES_CREATE", "CUSTOMERS_READ", "PRODUCTS_READ"}, "/pos", "Punto de venta", """
        En "Punto de venta" pasa cada artículo por el lector, o escribe su código o nombre y pulsa Enter. Elige el medio
        de pago y la cuenta; en efectivo, escribe lo "Recibido" para ver el cambio, y pulsa "Cobrar". Se emite una
        factura de contado a "Consumidor final", salvo que elijas otro cliente. Después pulsa "Imprimir recibo", de 80 o
        58 mm. Con descuento se vende desde "Facturación"."""),
    _article("fiar", "¿Cómo le fío a un cliente?", {"INVOICES_CREATE", "CUSTOMERS_READ", "PRODUCTS_READ"},
             "/pos", "Punto de venta", """
        En "Punto de venta" agrega los artículos y pulsa "Fiar". Elige al cliente, o pulsa "Cliente nuevo" y escribe su
        nombre, revisa la fecha en que pagará y pulsa "Confirmar fiado". A "Consumidor final" no se le puede fiar. La
        deuda queda en "Cuentas por cobrar". Cuando pague, completo o una parte, se cobra en "Caja"."""),
    _article("factura_no_se_emite", "¿Por qué no puedo emitir una factura?",
             {"INVOICES_CREATE", "CUSTOMERS_READ", "PRODUCTS_READ"}, "/invoices", "Facturación", """
        Causas habituales: no hay existencias suficientes de un producto que controla inventario; el comprobante es de
        crédito fiscal y el cliente no tiene cédula o RNC registrado; el cliente o un producto está inactivo; la fecha
        de emisión es futura; falta la fecha de vencimiento en una venta a crédito; o se agotó o venció la secuencia de
        comprobantes fiscales (NCF). El formulario marca el campo con el problema."""),
    _article("crear_cliente", "¿Cómo registro un cliente?", {"CUSTOMERS_CREATE"}, "/customers/new", "Nuevo cliente", """
        En "Clientes" pulsa "+ Nuevo cliente" y completa sus datos. La cédula o el RNC no se puede repetir en la misma
        empresa, y es obligatorio para facturarle con crédito fiscal."""),
    _article("crear_producto", "¿Cómo agrego un producto o servicio?", {"PRODUCTS_CREATE", "PRODUCTS_READ"},
             "/products/new", "Nuevo artículo", """
        En "Productos y servicios" pulsa "+ Nuevo artículo". Indica tipo, nombre, costo, precio de venta sin ITBIS y la
        tasa de ITBIS. Si dejas vacío el SKU, se genera solo. Con "Controlar existencias" se pide la existencia inicial
        y el stock mínimo, que es el que activa el aviso de stock bajo."""),
    _article("ajustar_existencias", "¿Cómo corrijo las existencias o hago un conteo físico?",
             {"INVENTORY_MANAGE", "PRODUCTS_READ"}, "/products/count", "Conteo físico", """
        Para varios productos, en "Productos y servicios" pulsa "Conteo físico", escribe cuánto hay de cada uno y pulsa
        "Registrar conteo". Los que dejes vacíos no cambian. Para uno solo, abre su ficha, entra en "Inventario" y pulsa
        "Ajustar existencias": pide el motivo y una explicación. Si alguien vende o compra el producto mientras cuentas,
        SaniGest te pide contarlo de nuevo. El cambio queda en el "Historial" de la ficha."""),
    _article("registrar_movimiento", "¿Cómo registro un ingreso o un gasto manual?", {"FINANCE_READ", "FINANCE_MANAGE"},
             "/movements", "Ingresos y egresos", """
        En "Ingresos y egresos" pulsa "+ Nuevo movimiento". Elige si es ingreso, egreso o transferencia interna e
        indica fecha, concepto, cuenta e importe. Los cobros de facturas y los pagos a proveedores aparecen solos: no
        hay que registrarlos a mano. Un movimiento registrado no se edita: si te equivocaste, abre su detalle, pulsa
        "Anular" y registra otro. Desde el detalle también puedes adjuntar su soporte (PDF o imagen)."""),
    _article("invitar_usuario", "¿Cómo invito a un usuario a la empresa?", {"MEMBERS_INVITE", "INVITATIONS_READ"},
             "/team/invitations", "Empresa y equipo", """
        En "Empresa y equipo", pestaña "Invitaciones", pulsa "+ Invitar usuario", escribe su correo, elige el rol y
        pulsa "Enviar invitación". Desde ahí también se reenvía o se revoca."""),
    _article("cambiar_rol", "¿Cómo cambio el rol de un usuario?", {"MEMBERS_READ", "MEMBERS_UPDATE_ROLE"},
             "/team/members", "Empresa y equipo", """
        En "Empresa y equipo", en la lista de usuarios de la empresa, abre las acciones de la persona y elige
        "Cambiar rol"."""),
)
BY_ID = {article.id: article for article in ARTICLES}


def allowed_articles(access: Access) -> list[Article]:
    return [article for article in ARTICLES if access.allows(article.permissions)]
