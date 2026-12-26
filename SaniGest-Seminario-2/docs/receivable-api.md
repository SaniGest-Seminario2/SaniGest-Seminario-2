# API de cuentas por cobrar y cobros (Billing Service)

Pantallas del frontend: `/receivables` (listado con indicadores y antigüedad), `/receivables/by-customer` (antigüedad
por cliente) y `/receivables/{invoiceId}` (ficha,
historial y "Registrar cobro").

## Modelo

Una **cuenta por cobrar** es una factura **emitida a crédito** (`status=ISSUED`, `paymentCondition=CREDIT`). Las de
contado nacen pagadas y los borradores no cuentan. Cada **cobro** (`invoice_payments`, inmutable, número `REC-000001`
por empresa) baja el `balance` de la factura en la misma transacción; `paymentStatus` pasa de `PENDING` a `PARTIAL` y a
`PAID`, y la `version` de la factura sube. Billing Service es el único dueño de `balance` y `paymentStatus`.

"Hoy" es la fecha de `America/Santo_Domingo` (`BusinessCalendar`), fijada una vez por solicitud: filtros, totales y
`daysOverdue` usan la misma. Vencida = saldo > 0 y `dueDate` < hoy.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC ReceivableService──▶ billing-service ──▶ PostgreSQL (invoices,
                   (forma)                                      │                   invoice_payments, payment_sequences)
                                                                ├─ user-service     GetCurrentUser (autor del cobro)
                                                                └─ company-service  CheckPermissions
```

- Mismo patrón que [invoice-api.md](invoice-api.md): el gateway valida la forma, `ReceivableFacade` autoriza fuera de
  la transacción y `ReceivableService @Transactional` bloquea la factura (`SELECT ... FOR UPDATE`), valida y escribe.
- Contrato: `libraries/billing-contract/src/main/proto/receivable.proto`; cliente:
  `libraries/grpc-communication/.../billing/ReceivableServiceClient`. Matriz service-auth: gateway →
  `sanigest.billing.v1.ReceivableService/*` (`config-data/billing-service.yml`).
- Esquema: Hibernate más `db/receivables.sql` (índices únicos de número e `Idempotency-Key`, FK a `invoices`, y el
  check que ata `paymentStatus` al saldo).

## Permisos

Ya existían en Company Service ([company-rbac.md](company-rbac.md)):

| Acción | Permiso | Roles |
|---|---|---|
| Listado, indicadores y ficha | `RECEIVABLES_READ` | OWNER, ADMIN, BILLER, CASHIER, ACCOUNTANT, VIEWER |
| Historial de cobros en la ficha | `PAYMENTS_READ` (sin él, `payments: []`) | OWNER, ADMIN, BILLER, CASHIER, ACCOUNTANT, VIEWER |
| Registrar un cobro | `PAYMENTS_CREATE` | OWNER, ADMIN, CASHIER |

## Endpoints

Todas exigen `Authorization: Bearer <JWT>` y responden con el sobre `ApiResponse` (`success`, `message`, `data`).
Dinero como string con 2 decimales; fechas `AAAA-MM-DD`.

### `GET /companies/{companyId}/receivables`

| Parámetro | Valores |
|---|---|
| `search` | Número, NCF o cliente (≤ 100) |
| `status` | `PENDING`, `PARTIAL`, `PAID`, `OVERDUE` |
| `aging` | `CURRENT`, `D1_30`, `D31_60`, `D61_90`, `D90_PLUS` |
| `customerId` | UUID |
| `from`, `to` | Rango sobre `dueDate` (también acota `collectedInRange` por fecha de cobro) |
| `includePaid` | `true`/`false` (por defecto, sin `status`, las pagadas no aparecen) |
| `sort` | `dueDate` (por defecto), `-dueDate`, `-balance` |
| `page`, `size` | Base 0 |

`data`: `{items[], page, size, totalElements, totalPages, summary}`. Cada fila: `invoiceId, invoiceNumber, ncf,
customerId, customerName, issueDate, dueDate, total, credited, collected, balance, paymentStatus, daysOverdue`. `credited` es la suma de sus
[notas de crédito](credit-note-api.md), que también bajan el saldo. `summary`
(sobre todo el filtro, no solo la página): `outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus,
collectedInRange`.

### `GET /companies/{companyId}/receivables/by-customer`

Antigüedad de saldos: una fila por cliente con saldo, de mayor a menor. Exige `RECEIVABLES_READ`. Solo admite `page` y `size`.
`data`: `{items[], page, size, totalElements, totalPages, summary, asOf}`. Cada fila: `customerId, customerName, outstanding,
overdue, current, d1_30, d31_60, d61_90, d90Plus`; `summary`, los mismos importes de todas las filas, no solo la página.
`asOf` es el "hoy" del cálculo: no hay reporte a una fecha pasada. Se agrupa por id; el nombre es el de los documentos
(si cambió, el último en orden alfabético).

### `GET /companies/{companyId}/receivables/customer-balances?customerIds=a,b`

Exige `RECEIVABLES_READ`. Entre 1 y 100 UUID separados por comas. `data`: `[{customerId, outstandingBalance}]`, con la suma
de los saldos de las facturas emitidas a crédito de cada cliente. Uno sin deuda, o que no existe en la empresa, llega con
`"0.00"`. Customer Service no conoce las facturas, por eso `outstandingBalance` es `null` en `GET /customers`.

### `GET /companies/{companyId}/receivables/{invoiceId}`

Los campos de la fila más `invoiceVersion`, `isrWithheld`, `itbisWithheld`, `isrWithholdable`, `itbisWithholdable` y `payments[]` (`id, number, amount, paymentDate, method, reference, notes,
createdBy` (nombre), `createdAt, isrWithheld, itbisWithheld, net, withholding`), en orden de fecha. `net` es el dinero que entró;
`withholding` siempre es `null` (solo lo usan los pagos a proveedores) y `method` es `null` si todo el cobro fue retención.
`isrWithholdable` e `itbisWithholdable` son lo que el cliente aún puede retener. 404 si no existe, es borrador, de contado o de otra empresa.

### `POST /companies/{companyId}/invoices/{invoiceId}/payments`

Header `Idempotency-Key: <UUID>` obligatorio. Body (solo estas propiedades):

```json
{ "amount": "500.00", "paymentDate": "2027-01-10", "method": "TRANSFER",
  "account": "<id de la cuenta>", "reference": "TRX-1", "notes": null, "invoiceVersion": 3 }
```

`method`: `CASH`, `TRANSFER`, `CARD`, `CHECK` (`reference` obligatoria con `TRANSFER` y `CHECK`, ≤ 50; `notes` ≤ 500).
`account`: la [cuenta de dinero](movement-api.md#cuentas-de-dinero), obligatoria. Billing comprueba que esté activa y sea de la
empresa (400 en `account`).
`isrWithheld` e `itbisWithheld` (opcionales): lo que retuvo el cliente, incluido en `amount`. Si suman todo el monto, `method` y
`account` no se admiten. Reglas: [withholdings.md](withholdings.md).
201 con `{payment, balance, paymentStatus, invoiceVersion, isrWithheld, itbisWithheld}`. Repetir con la misma clave (p. ej. tras un 504) devuelve
el mismo cobro sin duplicarlo.

| Caso | Respuesta |
|---|---|
| Forma inválida, `amount` ≤ 0 o mayor que el saldo, fecha anterior a la emisión, futura o de un [mes cerrado](month-close.md) | 400 con `campo: mensaje` |
| Retención mayor que el monto o que lo que falta por retener | 400 en `amount`, `isrWithheld` o `itbisWithheld` |
| Sin permiso | 403 |
| Factura inexistente o que no es cuenta por cobrar | 404 |
| Ya pagada o `invoiceVersion` no vigente | 409 (el frontend vuelve a pedir la ficha) |
| Servicios dependientes caídos o lentos | 503 / 504 |

## Pendientes

- Anular un cobro (`PAYMENTS_CANCEL`) y gestión de cartera (`RECEIVABLES_MANAGE`: notas, promesas de pago).
- Exportar el listado y el estado de cuenta.
