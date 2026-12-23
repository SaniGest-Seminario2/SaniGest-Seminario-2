# Cuentas por cobrar y cobros: contrato

**Implementado** en billing-service y el gateway; la referencia del backend es `docs/receivable-api.md`. El mock
autónomo `src/mocks/receivables.ts` (`VITE_MOCK_RECEIVABLES=true`) sigue disponible para los tests y para trabajar sin
backend. Sigue las convenciones de los
contratos reales `docs/purchase-api.md` y `docs/invoice-api.md` del backend. Si cambia, actualizar `model/types.ts`, el
mock y este archivo en el mismo PR.

## Modelo

Una **cuenta por cobrar** es una factura **emitida a crédito** (`paymentCondition=CREDIT`, `status=ISSUED`). Las de
contado nacen pagadas y no aparecen. El saldo baja con los **cobros**; `paymentStatus` pasa de `PENDING` a `PARTIAL` y
luego a `PAID`. billing-service es el dueño de `balance` y `paymentStatus` de la factura: al registrar un cobro los
actualiza (y sube la `version` de la factura).

## Convenciones (las de billing y purchasing)

- Envoltorio `ApiResponse` `{ success, message, data }`.
- Paginación `page` (0..10000) y `size` (1..100, por defecto 20); la respuesta trae `items, page, size, totalElements,
  totalPages` y `summary`, que suma **todo el filtro**, no solo la página.
- Dinero como string decimal con 2 decimales (`"1234.50"`); fechas de negocio `AAAA-MM-DD`; instantes ISO-8601 UTC.
- 400 con `data` = `"campo: mensaje; campo2: mensaje"`. 409 **enmascarado** (mismo mensaje para cualquier conflicto).
  503/504 si los servicios dependientes están caídos o lentos; el cliente no reintenta escrituras solo.
- **Hoy** = la fecha en la zona horaria de la empresa (`general.timezone` de la configuración, hoy siempre
  `America/Santo_Domingo`).

## Endpoints

### `GET /companies/{companyId}/receivables`

Parámetros: `search` (≤ 100; número, NCF o nombre del cliente, sin acentos ni mayúsculas), `status`, `aging`,
`customerId` (UUID), `from` y `to` (sobre `dueDate`, `from` ≤ `to`), `includePaid`, `page`, `size` y
`sort` (`dueDate` por defecto, `-dueDate` o `-balance`). Un valor no permitido → 400.

- `status`: `PENDING`, `PARTIAL`, `PAID` u `OVERDUE`. `OVERDUE` se calcula: `balance` > 0 y `dueDate` < hoy (vence hoy →
  aún no está vencida).
- Sin `status` se excluyen las pagadas, salvo con `includePaid=true`.
- `aging` (por días de atraso = hoy − `dueDate`, solo con saldo > 0): `CURRENT` (0: vence hoy o después), `D1_30`,
  `D31_60`, `D61_90` y `D90_PLUS` (> 90). Una pagada no tiene tramo.

Fila:

```json
{
  "invoiceId": "uuid", "invoiceNumber": "FAC-000123", "ncf": "B0100000123",
  "customerId": "uuid", "customerName": "Sarai Rodríguez",
  "issueDate": "2026-11-01", "dueDate": "2026-12-01",
  "total": "11800.00", "collected": "5900.00", "balance": "5900.00",
  "paymentStatus": "PARTIAL", "daysOverdue": 22
}
```

`summary`: `{ outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus, collectedInRange }`. Todos suman `balance`
de las filas del filtro, salvo `collectedInRange`: los cobros con `paymentDate` entre `from` y `to` (sin rango, todos) de
las cuentas que cumplen `search` y `customerId` (no le afectan estado ni antigüedad).
`outstanding = current + d1_30 + d31_60 + d61_90 + d90Plus` y `overdue = outstanding − current`.

### `GET /companies/{companyId}/receivables/{invoiceId}`

La fila más `invoiceVersion` (la `version` de la factura) y `payments[]` (del más antiguo al más reciente). 404 si la
factura no existe, es un borrador o es de contado. Sin `PAYMENTS_READ`, `payments` llega vacío.

### `POST /companies/{companyId}/invoices/{invoiceId}/payments`

Cabecera `Idempotency-Key: <UUID>` obligatoria (ausente o inválida → 400). La misma clave en la empresa devuelve el
resultado del primer registro (201) sin registrar otro cobro.

```json
{ "amount": "5900.00", "paymentDate": "2026-12-23", "method": "TRANSFER", "reference": "TRX-8812", "notes": "…", "invoiceVersion": 3 }
```

| Regla | Respuesta |
| --- | --- |
| `amount` con 2 decimales y > 0 | 400 `amount: Debe ser mayor que 0` |
| `amount` ≤ `balance` | 400 `amount: Supera el saldo pendiente` |
| `paymentDate` ≥ `issueDate` y ≤ hoy | 400 `paymentDate: …` |
| `method`: `CASH`, `TRANSFER`, `CARD` o `CHECK` | 400 `method: Valor no permitido…` |
| `reference` obligatoria con `TRANSFER` y `CHECK`; ≤ 50 | 400 `reference: …` |
| `notes` ≤ 500 | 400 `notes: …` |
| Factura ya pagada o `invoiceVersion` que no es la vigente | 409 (enmascarado) |

201:

```json
{ "payment": { "id": "uuid", "number": "REC-000001", "amount": "5900.00", "paymentDate": "2026-12-23", "method": "TRANSFER",
  "reference": "TRX-8812", "notes": null, "createdBy": "Ana Pérez", "createdAt": "2026-12-23T15:04:05Z" },
  "balance": "0.00", "paymentStatus": "PAID", "invoiceVersion": 4 }
```

`number` es correlativo por empresa. `createdBy` es el nombre visible del usuario (lo resuelve el servidor). Los cobros son
**inmutables**; la anulación (`PAYMENTS_CANCEL`) queda fuera de alcance.

## Permisos (`CompanyPermission`)

| Permiso | Para | Roles |
| --- | --- | --- |
| `RECEIVABLES_READ` | Listado y ficha | OWNER, ADMIN, BILLER, CASHIER, ACCOUNTANT, VIEWER |
| `PAYMENTS_READ` | Historial de cobros | Los mismos |
| `PAYMENTS_CREATE` | Registrar cobro | OWNER, ADMIN, CASHIER |
| `RECEIVABLES_MANAGE` | Futuras gestiones (recordatorios, acuerdos de pago). Sin UI ni endpoints por ahora | OWNER, ADMIN, ACCOUNTANT |

## Notas del frontend

- **Acceso** (`model/receivablesAccess.ts`): flag + `RECEIVABLES_READ` para la pantalla y el menú; `PAYMENTS_READ` para el
  historial (sin él, un aviso); `PAYMENTS_CREATE` para "Registrar cobro" (además, solo con saldo > 0).
- **Listado**: búsqueda en la URL como `q` y al API como `search`; `status`, `aging`, `includePaid`, `customerId`, `from` y
  `to` en la URL. `sort` no se envía (`dueDate`). Clic en un tramo de antigüedad aplica ese `aging` (otro clic lo quita).
- **Cobro** (`RegisterPaymentModal.tsx`): esquema compartido con el mock (`model/schemas.ts`). Una `Idempotency-Key` por
  apertura del modal; tras un 504 "Reintentar" repite el cuerpo con la misma clave; tras un 400 o un 409 la clave se
  renueva si cambia el cuerpo. 409 → se relee la cuenta y se avisa "La factura cambió; revisa el saldo".
- **Invalidación**: el cobro invalida las etiquetas `Receivable`, `Invoice` (ficha de la factura) y `Customer` (saldo del
  cliente, cuando exista `outstandingBalance`).
- **Mock autónomo**: facturas propias `FAC-9xxxxx` (no existen en billing-service) y clientes del mock de clientes. Por
  eso con el mock activo se muestra "Datos de prueba" y se deshabilitan los enlaces a `/invoices/:id`. Fecha inyectable
  (`createReceivablesHandlers({ now })`): los datos se fechan respecto de "hoy".

## Pendiente en el backend

1. API de cuentas por cobrar y de cobros (este contrato).
2. billing-service actualiza `balance`, `paymentStatus` y `version` de la factura al registrar un cobro.
3. customer-service: `outstandingBalance` del cliente (hoy llega `null`).
