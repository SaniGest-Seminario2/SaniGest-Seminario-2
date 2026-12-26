# API de cuentas por pagar y pagos a proveedores (Purchasing Service)

Pantallas del frontend: `/payables` (listado con indicadores y antigüedad), `/payables/by-supplier` (antigüedad por
proveedor) y `/payables/{purchaseId}` (ficha,
historial y "Registrar pago") y `/payables/import` (saldos iniciales desde Excel). Espejo de [receivable-api.md](receivable-api.md).

## Modelo

Una **cuenta por pagar** es una compra, un gasto o un activo **registrado a crédito** (`status=REGISTERED`,
`paymentCondition=CREDIT`). Las de contado nacen pagadas y los borradores no cuentan. También lo es un [saldo inicial](#saldos-iniciales). Cada **pago**
(`purchase_payments`, inmutable, número `PAG-000001` por empresa) baja el `balance` de la compra en la misma
transacción; `paymentStatus` pasa de `PENDING` a `PARTIAL` y a `PAID`, y la `version` de la compra sube. Purchasing
Service es el único dueño de `balance` y `paymentStatus`: la ficha de compras ([purchase-api.md](purchase-api.md))
muestra los valores que movieron los pagos.

"Hoy" es la fecha de `America/Santo_Domingo` (`BusinessCalendar`), fijada una vez por solicitud: filtros, totales y
`daysOverdue` usan la misma. Vencida = saldo > 0 y `dueDate` < hoy.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC PayableService──▶ purchasing-service ──▶ PostgreSQL (purchases,
                   (forma)                                   │                       purchase_payments,
                                                             │                       supplier_payment_sequences)
                                                             ├─ user-service     GetCurrentUser (autor del pago)
                                                             └─ company-service  CheckPermissions
```

Cada pago se publica por el outbox en `purchasing.supplier-payments.v1` para ingresos y egresos
([movement-api.md](movement-api.md)).

- Mismo patrón que cuentas por cobrar: el gateway (`PayableGatewayController`) valida la forma, `PayableFacade`
  autoriza fuera de la transacción con una sola llamada a `CheckPermissions`, y `PayableService @Transactional`
  bloquea la compra (`SELECT ... FOR UPDATE`), valida (`SupplierPaymentPolicy`) y escribe.
- Contrato: `libraries/purchasing-contract/src/main/proto/payable.proto`; cliente:
  `libraries/grpc-communication/.../purchasing/PayableServiceClient`. Matriz service-auth: gateway →
  `sanigest.purchasing.v1.PayableService/*` (`config-data/purchasing-service.yml`).
- Esquema: Hibernate más `db/payables.sql` (secuencia por empresa, índices únicos de número e `Idempotency-Key`, FK a
  `purchases`, y el check que ata `paymentStatus` al saldo).

## Permisos

Ya existían en Company Service ([company-rbac.md](company-rbac.md)). Además del permiso de la acción, cada registro
exige el de lectura de su tipo: `PURCHASES_READ` para compras y activos, `EXPENSES_READ` para gastos. El listado
muestra solo los tipos legibles (un `PURCHASING_MANAGER` no ve gastos); una ficha de un tipo no legible responde 403.

| Acción | Permiso | Roles |
|---|---|---|
| Listado, indicadores, ficha e historial | `PAYABLES_READ` | OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT, VIEWER |
| Registrar un pago; importar y eliminar saldos iniciales | `PAYABLES_MANAGE` | OWNER, ADMIN, ACCOUNTANT |

## Endpoints

Todas exigen `Authorization: Bearer <JWT>` y responden con el sobre `ApiResponse` (`success`, `message`, `data`).
Dinero como string con 2 decimales; fechas `AAAA-MM-DD`.

### `GET /companies/{companyId}/payables`

| Parámetro | Valores |
|---|---|
| `search` | Número, factura del proveedor, NCF, proveedor o concepto (≤ 100) |
| `status` | `PENDING`, `PARTIAL`, `PAID`, `OVERDUE` |
| `aging` | `CURRENT`, `D1_30`, `D31_60`, `D61_90`, `D90_PLUS` |
| `type` | `PURCHASE`, `EXPENSE`, `ASSET` (sin él, todos los legibles) |
| `supplierId` | UUID |
| `from`, `to` | Rango sobre `dueDate` (también acota `paidInRange` por fecha de pago) |
| `includePaid` | `true`/`false` (por defecto, sin `status`, las pagadas no aparecen) |
| `sort` | `dueDate` (por defecto), `-dueDate`, `-balance` |
| `page`, `size` | Base 0 |

`data`: `{items[], page, size, totalElements, totalPages, summary}`. Cada fila: `purchaseId, purchaseNumber, type,
concept, lineCount, supplierId, supplierName, supplierInvoiceNumber, ncf, documentDate, dueDate, total, credited, debited, paid, balance,
paymentStatus, daysOverdue, openingBalance` (`supplierInvoiceNumber` y `ncf` son `null` si no tienen). `summary` (sobre todo el
filtro, no solo la página): `outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus, paidInRange`.

### `GET /companies/{companyId}/payables/by-supplier`

Antigüedad de saldos: una fila por proveedor con saldo, de mayor a menor. Exige `PAYABLES_READ`. Solo suma los tipos legibles. Solo admite `page` y `size`.
`data`: `{items[], page, size, totalElements, totalPages, summary, asOf}`. Cada fila: `supplierId, supplierName, outstanding,
overdue, current, d1_30, d31_60, d61_90, d90Plus`; `summary`, los mismos importes de todas las filas, no solo la página.
`asOf` es el "hoy" del cálculo: no hay reporte a una fecha pasada. Se agrupa por id; el nombre es el de los documentos
(si cambió, el último en orden alfabético).

### `GET /companies/{companyId}/payables/{purchaseId}`

Los campos de la fila más `purchaseVersion`, `isrWithheld`, `itbisWithheld`, `withholdable` y `payments[]` (`id, number, amount, paymentDate, method, reference, notes,
createdBy` (nombre), `createdAt, isrWithheld, itbisWithheld, net, withholding`), del más antiguo al más reciente. `net` es el
dinero que salió; `withholding` es `null` o `{isr, itbis}`, cada uno `null` o `{concept, rate, base, amount}`.
`withholdable` (`isrBase, itbisBase, isrConcept, supplierTaxId`) es lo que aún se puede retener. 404 si no existe, es borrador, de contado o de otra
empresa.

### `GET /companies/{companyId}/withholding-rates`

Exige `PAYABLES_READ`. `data`: `[{concept, validFrom, rate}]`, todas las tasas, también las anteriores.

### `POST /companies/{companyId}/purchases/{purchaseId}/payments`

Header `Idempotency-Key: <UUID>` obligatorio. Body (solo estas propiedades):

```json
{ "amount": "500.00", "paymentDate": "2027-01-10", "method": "TRANSFER",
  "account": "<id de la cuenta>", "reference": "TRX-1", "notes": null, "purchaseVersion": 3 }
```

`method`: `CASH`, `TRANSFER`, `CARD`, `CHECK` (`reference` obligatoria con `TRANSFER` y `CHECK`, ≤ 50; `notes` ≤ 500).
`account`: la [cuenta de dinero](movement-api.md#cuentas-de-dinero), obligatoria. Solo se
comprueba su forma: el catálogo es de Billing Service.
`withholding` (opcional): `{ "isrConcept": "ISR_FEES", "isrBase": "10000.00", "itbisConcept": null, "itbisBase": null }`. El
servidor calcula los importes; `amount` incluye lo retenido. Reglas y tasas: [withholdings.md](withholdings.md).
201 con `{payment, balance, paymentStatus, purchaseVersion, isrWithheld, itbisWithheld, withholdable}`. Repetir con la misma clave (p. ej. tras un 504) devuelve
el mismo pago sin duplicarlo.

| Caso | Respuesta |
|---|---|
| Forma inválida, `amount` ≤ 0 o mayor que el saldo, fecha anterior al documento, futura o de un [mes cerrado](month-close.md) | 400 con `campo: mensaje` |
| Base mayor que lo que falta por retener, otro concepto de ISR, o exento por la Norma 02-2026 | 400 en `withholding.…` |
| Sin permiso (`PAYABLES_MANAGE` o lectura del tipo) | 403 |
| Compra inexistente o que no es cuenta por pagar | 404 |
| Ya pagada o `purchaseVersion` no vigente | 409 (el frontend vuelve a pedir la ficha) |
| Servicios dependientes caídos o lentos | 503 / 504 |

## Saldos iniciales

Lo que la empresa ya debía a sus proveedores al empezar a usar SaniGest. Se guarda en la misma tabla con `status=OPENING_BALANCE`, así que aparece en el listado,
la antigüedad y los saldos, y se paga con el mismo endpoint, pero **no es una compra**: no está en sus listados ni en su ficha (404), no
admite notas, no publica eventos y no entra en los reportes ni en el [606](tax-report-606.md). En la fila y la ficha lleva `openingBalance: true`,
el número que traía el documento y `ncf` vacío.

### `POST /companies/{companyId}/payables/opening-balances/import`

Exige `PAYABLES_MANAGE` y el permiso de lectura de cada tipo. Funciona como la [importación de clientes](customer-api.md#importación-post-companiescompanyidcustomersimport): entre 1 y 100 filas,
`validateOnly`, todo o nada, errores `rows[3].balance: …` y `{newCount, existingRows}`. Cada fila:

```json
{ "supplierTaxId": "401007551", "supplierName": null, "type": "EXPENSE", "number": "2026-0415", "documentDate": "2026-11-15",
  "dueDate": "2026-12-15", "balance": "11800.00", "itbis": "1800.00" }
```

- `supplierTaxId` manda sobre `supplierName`; basta uno. Debe estar registrado (también inactivo): si no existe, o el nombre es de
  varios, la fila se rechaza.
- `number` ≤ 20. Un saldo es el mismo si coinciden el proveedor y el número, sin distinguir mayúsculas: repetir la importación no duplica.
- `documentDate` no puede ser futura; sin `dueDate`, vence ese día. `balance` es lo que falta por saldar, con ITBIS.
- `itbis` (opcional) es la parte del saldo que es ITBIS: fija lo máximo que se puede [retener](withholdings.md) al saldarlo.
- `type`: `PURCHASE` (por defecto), `EXPENSE` o `ASSET`. Solo a un gasto se le retiene ISR.

### `DELETE /companies/{companyId}/payables/opening-balances/{purchaseId}`

Para corregir una importación. Mismo permiso. 404 si no es un saldo inicial; 409 si ya tiene pagos.

## Pendientes

- Anular un pago y el saldo pendiente por proveedor (`outstandingBalance` de la ficha del proveedor sigue en `null`).
- Exportar el listado y el estado de cuenta por proveedor.
