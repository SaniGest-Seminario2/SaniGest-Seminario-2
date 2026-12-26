# API de ingresos y egresos (Billing Service)

Pantallas del frontend: `/movements` (listado, indicadores y gráficos), "Detalle del movimiento" y "Nuevo movimiento".

## Modelo

Un **movimiento** es una entrada o salida efectiva de dinero. No se edita. Solo uno manual se puede anular aquí; los demás
se corrigen en su módulo.

| `origin` | Tipo | `number` | `sourceId` | De dónde sale |
|---|---|---|---|---|
| `COLLECTION` | `INCOME` | `REC-…` | factura | `invoice_payments` ([receivable-api.md](receivable-api.md)) |
| `CASH_SALE` | `INCOME` | `FAC-…` | factura | `invoices` emitidas de contado ([invoice-api.md](invoice-api.md)) |
| `SUPPLIER_PAYMENT` | `EXPENSE` | `PAG-…` | compra | Purchasing Service, por Kafka ([payable-api.md](payable-api.md)) |
| `CASH_PURCHASE` | `EXPENSE` | `CMP-…` | compra | Purchasing Service, por el mismo topic ([purchase-api.md](purchase-api.md)) |
| `CREDIT_NOTE_REFUND` | `EXPENSE` | `NC-…` | factura | `credit_notes` con dinero devuelto ([credit-note-api.md](credit-note-api.md)) |
| `SUPPLIER_NOTE` | `INCOME` si es de crédito, `EXPENSE` si es de débito | `NPR-…` | compra | Purchasing Service, por el mismo topic, solo si movió dinero ([supplier-note-api.md](supplier-note-api.md)) |
| `MANUAL` | cualquiera | `MOV-…`, correlativo por empresa | `null` | `manual_movements`, registrado por esta API |

- Un cobro en caja (`RCJ-…`, [cash-api.md](cash-api.md)) ya crea sus `REC-…`: solo se listan estos, o se contaría dos
  veces.
- Una transferencia interna mueve dinero entre cuentas propias: se lista, pero no suma en ningún total. Su `category`,
  su `method` y su `party` son `null`.
- La fecha de una venta de contado es la de emisión; la de una compra de contado, la del documento. Las de importe 0 no
  se listan. Su `createdBy` es `null`: la factura y la compra no guardan quién las registró.
- Lo registrado antes de pedir la cuenta tiene `account: null`, y las operaciones de contado también `method: null`. No se
  les asigna una por defecto. El filtro `method` no las devuelve.
- Categoría de un cobro: "Cobros de clientes"; de una venta de contado: "Ventas de contado"; de una
  nota de crédito: "Devoluciones a clientes". La de un pago o una compra
  de contado sale de la compra: "Compras de mercancía", o la categoría
  del gasto o del activo ("Alquiler", "Mobiliario"…). Lo que devuelve un proveedor va en "Devoluciones de proveedores" o, si es
  de un activo, en "Devoluciones de activos".

### Anulación

- Exige un motivo y no se puede deshacer. Guarda quién la hizo y cuándo.
- El movimiento sigue en el listado, en la búsqueda y en el CSV, con `voided: true`. Deja de contar en `summary` y en los
  saldos, también en los de períodos pasados.
- Conserva su soporte, que ya no se puede reemplazar.

### Soporte

- Un movimiento manual admite un documento: PDF, PNG o JPEG de hasta 5 MB. Subir otro reemplaza el anterior.
- El tipo se comprueba por el contenido del archivo, no solo por su `Content-Type`. No se busca malware.
- Se guarda en la base de Billing (`movement_supports`, `bytea`): entra en sus copias de seguridad y no necesita otro
  servicio. Si su volumen pesa en la base, el paso siguiente es moverlo a S3.

### Cuentas de dinero

Cada empresa tiene su catálogo (`money_accounts`): cajas (`CASH`), bancos (`BANK`) y tarjetas por liquidar (`CARD`).

- La primera consulta crea "Caja general", "Caja chica" y "Tarjetas por liquidar". Los bancos los añade cada empresa.
- El nombre es único en la empresa, sin distinguir mayúsculas. Al cambiarlo, sus movimientos muestran el nuevo.
- No se borran: una inactiva conserva sus movimientos y no admite nuevos.
- Los movimientos anteriores al catálogo usaban una lista fija. `db/movements.sql` los migra al arrancar y elimina las
  columnas antiguas: **volver a una versión anterior de billing-service exige restaurar la base**.

### Saldos

- Cada cuenta puede tener un **saldo de partida**: lo que había al **empezar** el día `startingDate`. Se puede corregir.
- Desde ese día, incluido, suman las entradas y restan las salidas que lleven esa cuenta. Una transferencia interna resta
  en el origen y suma en el destino.
- En un período, el saldo inicial es el del comienzo de `from`, o el de partida si la cuenta empezó después. El final
  incluye `to`. Así, final − inicial son siempre los movimientos contados.
- Son `null` sin saldo de partida, o si este es posterior al período.
- Los totales del listado suman las cuentas con saldo, también las inactivas. Solo dependen de `from` y `to`: con otro
  filtro, inicial + `net` no tiene por qué dar el final.
- Lo que tiene la cuenta sin especificar no cuenta en ninguna: conviene que el saldo de partida sea posterior.
- El saldo de partida no puede ser negativo; el calculado, sí.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC MovementService──▶ billing-service ──▶ PostgreSQL (invoice_payments, invoices,
                   (forma)                                    │      ▲            supplier_payment_movements,
                                                              │      │            manual_movements, movement_supports,
                                                              │      │            movement_sequences, money_accounts)
                                                              │      └── Kafka purchasing.supplier-payments.v1 ◀── outbox
                                                              ├─ user-service     GetCurrentUser        de purchasing-service
                                                              └─ company-service  CheckPermissions
```

- **Dueño: billing-service.** Ya tiene los cobros, así que no se duplican. La entidad de solo lectura `Movement`
  (`@Subselect`) une las cuatro tablas; filtros, paginación y resumen se calculan sobre ella en la base.
- `MovementFacade` autoriza fuera de la transacción; `MovementService @Transactional` lee y registra.
- Contrato: `libraries/billing-contract/src/main/proto/movement.proto`. Cliente:
  `libraries/grpc-communication/.../billing/MovementServiceClient`.
- Un movimiento manual conciliado con el banco no se anula hasta deshacer la conciliación: 400 en `reason`
  ([bank-reconciliation.md](bank-reconciliation.md)).
- Matriz service-auth: gateway → `sanigest.billing.v1.MovementService/*` en `config-data/billing-service.yml`.
- Esquema: `db/movements.sql`.

### Pagos a proveedores y compras de contado (`purchasing.supplier-payments.v1`)

- Evento `SupplierPaymentRegisteredEvent` (`libraries/purchasing-event-contract`). Purchasing lo guarda en su outbox en la
  misma transacción que el pago. Clave = `companyId`.
- Una compra de contado se publica al registrarla, con `paymentId` igual a `purchaseId`: así la distingue Billing.
- El evento lleva la cuenta elegida. Purchasing no comprueba que exista (el catálogo es de Billing): si no es de la
  empresa, Billing guarda el movimiento sin cuenta.
- **Orden de despliegue: billing-service antes que purchasing-service.** Una versión anterior de Billing rechazaría las
  compras de contado antiguas, que llegan sin medio de pago.
- Los pagos y las compras de contado anteriores a este evento se registran al arrancar purchasing-service (`SupplierPaymentBackfill`).
- Billing los copia en `supplier_payment_movements`. La clave primaria `payment_id` descarta las reentregas. Un mensaje
  inválido va a `rejected_movement_messages` (solo coordenadas y motivo) y no detiene el topic.
- Consistencia eventual: un pago aparece aquí poco después de registrarse. Con Kafka caído, aparece al recuperarse.
- Retención de 7 días en el topic, porque lleva nombres, referencias bancarias y notas.

| Variable | Por defecto |
|---|---|
| `PURCHASING_SUPPLIER_PAYMENTS_TOPIC` | `purchasing.supplier-payments.v1` |
| `BILLING_KAFKA_ENABLED` | `true` |
| `BILLING_KAFKA_GROUP_ID` | `sanigest-billing-service-v1` |

## Permisos

| Acción | Permiso | Roles |
|---|---|---|
| Listado, detalle, saldos y descarga del soporte | `FINANCE_READ` | OWNER, ADMIN, ACCOUNTANT, VIEWER |
| Leer las cuentas | `FINANCE_READ` o uno de los que registran dinero: `INVOICES_CREATE`, `PAYMENTS_CREATE`, `PURCHASES_CREATE`, `EXPENSES_CREATE`, `PAYABLES_MANAGE` | Los de cada permiso |
| Registrar, anular y adjuntar soportes; crear y editar cuentas; fijar su saldo de partida | `FINANCE_MANAGE` | OWNER, ADMIN, ACCOUNTANT |
| Exportar el CSV | `FINANCE_READ` y `REPORTS_EXPORT` | OWNER, ADMIN, ACCOUNTANT |

## Endpoints

Todas exigen `Authorization: Bearer <JWT>` y responden con el sobre `ApiResponse`, salvo las dos que devuelven un
archivo (sus errores sí lo llevan). Dinero como texto con 2 decimales,
siempre positivo salvo `net`; fechas `AAAA-MM-DD` en `America/Santo_Domingo`.

| Método y ruta | Respuesta |
|---|---|
| `GET /companies/{companyId}/movements` | 200 con la página y `summary` |
| `GET /companies/{companyId}/movements/{id}` | 200 con el detalle |
| `POST /companies/{companyId}/movements` | 201 con el detalle |
| `GET /companies/{companyId}/movements/export` | 200 con el CSV |
| `POST /companies/{companyId}/movements/{id}/void` | 200 con el detalle |
| `PUT /companies/{companyId}/movements/{id}/support?fileName=` | 200 con el detalle |
| `GET /companies/{companyId}/movements/{id}/support` | 200 con el archivo |
| `GET /companies/{companyId}/money-accounts` | 200 con todas las cuentas, por nombre |
| `POST /companies/{companyId}/money-accounts` | 201 con la cuenta, activa |
| `PUT /companies/{companyId}/money-accounts/{id}` | 200 con la cuenta |
| `GET /companies/{companyId}/money-accounts/balances` | 200 con todas las cuentas y sus saldos, por nombre |
| `PUT /companies/{companyId}/money-accounts/{id}/starting-balance` | 200 con la cuenta y su saldo actual |

### Listado

Del más reciente al más antiguo; no hay parámetro de orden. Parámetros, todos opcionales:

| Parámetro | Valores |
|---|---|
| `search` | número, concepto o referencia (≤ 100), sin distinguir mayúsculas ni acentos |
| `from`, `to` | `AAAA-MM-DD`, sobre `date`, ambos incluidos |
| `type` | `INCOME`, `EXPENSE`, `INTERNAL_TRANSFER` |
| `origin` | `COLLECTION`, `CASH_SALE`, `SUPPLIER_PAYMENT`, `CASH_PURCHASE`, `CREDIT_NOTE_REFUND`, `SUPPLIER_NOTE`, `MANUAL` |
| `method` | `CASH`, `TRANSFER`, `CARD`, `CHECK` |
| `category` | texto exacto (≤ 100), de `summary.categories` |
| `page`, `size` | base 0; 1–100 (20 por defecto) |

```json
{
  "items": [ { "id": "…", "number": "PAG-000004", "date": "2026-12-23", "concept": "Alquiler del local",
               "category": "Alquiler", "type": "EXPENSE", "origin": "SUPPLIER_PAYMENT", "method": "TRANSFER",
               "amount": "25000.00", "voided": false } ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1,
  "summary": {
    "income": "0.00", "expense": "25000.00", "net": "-25000.00", "openingBalance": null, "closingBalance": null,
    "byDay": [ { "day": "2026-12-23", "income": "0.00", "expense": "25000.00" } ],
    "expensesByCategory": [ { "category": "Alquiler", "total": "25000.00" } ],
    "categories": [ "Alquiler" ]
  }
}
```

`summary` cubre todo el filtro, no solo la página:

- `byDay`: del día más antiguo al más reciente, solo los que tienen entradas o salidas.
- `expensesByCategory`: de mayor a menor.
- `categories`: sin aplicar el filtro `category`, para que al elegir una no desaparezcan las demás.
- `openingBalance` y `closingBalance`: ver "Saldos". `null` si ninguna cuenta tiene saldo en el período.

### Detalle

La fila más `account`, `destinationAccount`, `party`, `reference`, `notes`, `sourceId`, `createdBy` (nombre) y
`createdAt`. Las cuentas van como `{ "id": "…", "name": "Caja general" }`. Además, `null` mientras no los haya:

- `voidReason`, `voidedBy` (nombre) y `voidedAt`.
- `support`: `{ "fileName", "contentType", "size", "uploadedBy", "uploadedAt" }`, con `size` en bytes.

### Registrar un movimiento manual

Exige `Idempotency-Key` (UUID): con la misma clave, la respuesta repite el movimiento original. Rechaza propiedades
desconocidas (400).

```jsonc
{ "type": "INCOME", "date": "2026-12-23", "category": "Aportación de socios", "concept": "Aporte de capital",
  "method": "TRANSFER", "account": "<id de la cuenta>", "party": "Luisa Gómez", "reference": "TRX-1",
  "amount": "500.00", "notes": null }

{ "type": "INTERNAL_TRANSFER", "date": "2026-12-23", "concept": "Reposición de caja chica",
  "account": "<id>", "destinationAccount": "<otro id>", "reference": null, "amount": "5000.00", "notes": null }
```

| Campo | Regla |
|---|---|
| `date` | No posterior a hoy ni de un [mes cerrado](month-close.md). Tampoco se anula un movimiento de un mes cerrado |
| `concept` | Obligatorio, ≤ 200 |
| `amount` | > 0, 2 decimales |
| `account` | Obligatoria: recibe en un ingreso, paga en un egreso, origen en una transferencia. Id de una cuenta activa de la empresa |
| `destinationAccount` | Solo en una transferencia, donde es obligatoria y distinta de `account` |
| `category` | Obligatoria salvo en una transferencia, donde no se admite |
| `method` | Igual que `category` |
| `party` | Opcional, ≤ 200; no se admite en una transferencia |
| `reference` | ≤ 50; obligatoria con `TRANSFER` y `CHECK` |
| `notes` | Opcional, ≤ 500 |

Categorías:

- `INCOME`: Aportación de socios, Préstamo recibido, Intereses bancarios, Otros ingresos.
- `EXPENSE`: Retiro de socios, Amortización de préstamo, Comisiones bancarias, Pago de impuestos, Otros egresos.

Un cobro o un pago con [retenciones](withholdings.md) aparece por el dinero que se movió, sin lo retenido. "Pago de impuestos"
es para lo que se le entrega a la DGII.

### Anular

`POST …/{id}/void` con `{ "reason": "Importe equivocado" }`: obligatorio, ≤ 500. No lleva `Idempotency-Key`: repetirla
responde 409. Tras un 504, consultar el detalle.

### Adjuntar y descargar el soporte

- `PUT …/{id}/support?fileName=recibo.pdf`: el cuerpo es el archivo tal cual, con su `Content-Type` (`application/pdf`,
  `image/png` o `image/jpeg`). `fileName`: obligatorio, ≤ 150; se descartan las carpetas. Repetirla da el mismo resultado.
- `GET …/{id}/support`: siempre como descarga (`Content-Disposition: attachment`, `nosniff`, sin caché).

### Exportar

Los filtros del listado, sin `page` ni `size`; hasta 5.000 filas, o 400 con el motivo. Separador `;`, UTF-8 con BOM, cada
campo entre comillas y las fórmulas neutralizadas. Importe sin signo: lo da la columna Tipo. Lo anulado lleva "Anulado" en
Estado.

### Cuentas

```jsonc
// GET: lista de cuentas
{ "id": "…", "name": "Banco Popular", "type": "BANK", "active": true }
// POST: { "name", "type" }      PUT: { "name", "type", "active" }, reemplaza los tres
```

`name`: obligatorio, ≤ 60. El `PUT` no lleva versión: gana el último.

```jsonc
// GET …/balances?from=2026-12-01&to=2026-12-31 (ambos opcionales)
{ "id": "…", "name": "Banco Popular", "type": "BANK", "active": true, "startingBalance": "1000.00",
  "startingDate": "2026-12-01", "openingBalance": "1000.00", "closingBalance": "1250.00" }
// PUT …/{id}/starting-balance: responde lo mismo, sin límite de fechas
{ "amount": "1000.00", "date": "2026-12-01" }
```

`amount`: ≥ 0, 2 decimales. `date`: no posterior a hoy; ni ella ni la que reemplaza, de un [mes cerrado](month-close.md). Repetir el `PUT` da el mismo resultado.

El RPC `GetCashFlow` agrupa estos mismos movimientos por actividad: ver [report-api.md](report-api.md).

## Errores

| Código | Caso |
|---|---|
| 400 | Forma inválida o una regla incumplida (`campo: mensaje`) |
| 401 | Sin token o inválido |
| 403 | Sin el permiso necesario |
| 404 | El movimiento no existe, es de otra empresa, el id no es un UUID o no tiene soporte |
| 409 | Ya existe una cuenta con ese nombre, o el movimiento está anulado (al anular o adjuntar) |
| 413 | El soporte supera los 5 MB |
| 415 | El soporte no es PDF, PNG ni JPEG |
| 503, 504 | Servicio no disponible o sin respuesta a tiempo. Un alta se puede repetir con la misma clave |
