# Caja y cobros: contrato propuesto

**No hay backend.** Este archivo es la propuesta. Copia las convenciones de `docs/receivable-api.md` del backend
(SaniGest-Seminario-2), que es el contrato real: envoltorio `{ success, message, data }`, `Idempotency-Key` (UUID) en
las escrituras, dinero como string con 2 decimales, 400 con `data` = `campo: mensaje; …`, 409 enmascarado
("La operación entra en conflicto con el estado actual de los datos"), 503/504 del gateway y "hoy" en
`America/Santo_Domingo`.

Las pantallas van detrás de `VITE_FEATURE_CASH=true`. `src/mocks/cash.ts` simula este contrato para los tests y, con
`VITE_MOCK_CASH=true`, en el navegador. Si el contrato cambia, actualiza `model/types.ts`, el mock y estas notas en el
mismo PR.

## Modelo

- **Turno de caja** (`cashSession`): un usuario abre **su** turno con un fondo inicial. Hay un solo turno abierto por
  usuario y empresa. Se cierra con un arqueo: efectivo contado frente a esperado, con la diferencia.
- **Cobro en caja** (`collection`): se aplica a una cuenta por cobrar, es decir, una factura emitida a crédito con
  saldo. Admite de 1 a 5 medios de pago. Lo aplicado es `min(recibido, saldo)`. El excedente solo se entrega como
  cambio en efectivo y no puede superar el efectivo recibido.
- En el backend, cada cobro crea los **pagos de factura reales** de billing (`POST /invoices/{id}/payments`), uno por
  medio. Cada pago lleva el importe aplicado y el cambio se descuenta del efectivo. Esos pagos quedan asociados al turno.

## Endpoints (`/companies/{companyId}/cash-sessions`)

| Método y ruta | Cuerpo | Respuesta | Errores |
|---|---|---|---|
| `GET /current` | — | 200 el turno abierto del usuario | 404 si no hay |
| `POST /` + `Idempotency-Key` | `{ openingFloat }` (≥ 0) | 201 turno | 400; 409 si ya tiene uno abierto |
| `POST /{id}/close` + `Idempotency-Key` | `{ countedCash, notes?, version }` | 200 turno cerrado | 400 (`notes` obligatoria si la diferencia ≠ 0); 409 si ya está cerrado o la versión no es la vigente |
| `GET /{id}` | — | 200 turno + `collections[]` (del más reciente al más antiguo) | 404 |
| `GET /?status&from&to&cashierId&page&size` | — | 200 página de turnos (por `openedAt` descendente) | 400 |
| `POST /{id}/collections` + `Idempotency-Key` | ver abajo | 201 | 400, 404, 409 |

**Turno**: `id, number (CAJ-000001), cashierId, openedBy, openedAt, openingFloat, status (OPEN|CLOSED), version,
totals { collected, cash, cashChange, netCash, otherMethods, expectedCash, count }`. Cuando está cerrado también trae
`countedCash, difference, closedAt, closedBy, notes`.

- `netCash` = `cash − cashChange`.
- `expectedCash` = `openingFloat + cash − cashChange`.
- `difference` = `countedCash − expectedCash`. Es negativa si falta efectivo.

**Cobro**: el cuerpo es `{ invoiceId, invoiceVersion, tenders: [{ method (CASH|CARD|TRANSFER|CHECK), amount, reference? }],
notes?, sessionVersion }`.

- Debe tener entre 1 y 5 medios, y cada `amount` debe ser > 0.
- `reference` es obligatoria con TRANSFER y CHECK, y tiene como máximo 50 caracteres.
- Si `recibido − saldo` supera el efectivo total, responde 400 `tenders: El excedente no puede superar el efectivo
  recibido`.
- El turno debe estar abierto y ser del usuario. Si no es suyo, responde 404.
- Responde 409 si la factura ya está pagada o cambió de versión, o si el turno cambió de versión o está cerrado. El
  conflicto se evalúa antes que el saldo.
- La respuesta 201 es `{ collection { id, number (REC-…), invoiceId, invoiceNumber, customerName, received, applied,
  change, tenders[], notes, createdAt }, invoice { balance, paymentStatus, invoiceVersion }, session { totals, version } }`.

## Notas del frontend

- **Acceso** (`model/cashAccess.ts`): `PAYMENTS_CREATE` permite operar la caja en `/cash`. Ver el historial de todos los
  cajeros exige `FINANCE_READ` + `FINANCE_MANAGE`, porque VIEWER tiene `FINANCE_READ` y no debe ver el módulo (ver los
  tickets). El listado de facturas pendientes exige `RECEIVABLES_READ`. El menú "Caja" lleva a `/cash` si el usuario
  opera; si solo ve el historial (ACCOUNTANT), lleva a `/cash/sessions`.
- **Facturas pendientes**: salen de la API real de cuentas por cobrar, `GET /receivables` (sin `includePaid`, así que solo las PENDING, PARTIAL y OVERDUE)
  con `search` y paginación. El editor lee `GET /receivables/{id}` para obtener el saldo y `invoiceVersion`.
- **Idempotencia**: el editor de cobro y cada apertura del diálogo de turno usan una clave cada uno.
  - 504: "Reintentar" con la misma clave.
  - 409: clave nueva, relectura de la factura y del turno, y un aviso. Si la factura ya está pagada, el editor se
    cierra con "Esta factura ya está pagada".
  - 400: la clave se renueva si cambia el cuerpo.
- **Invalidaciones tras un cobro**: `CashSession`, `Receivable` (listado, detalle y `summary`), `Invoice` y `Customer`.
  Los totales y la versión del turno se aplican desde la respuesta.
- **Tarjeta**: la maqueta distingue crédito y débito, pero el backend solo tiene `CARD`. Se muestra una sola opción,
  "Tarjeta".
- **Mock de caja** (`src/mocks/cash.ts`):
  - Solo simula los turnos y **no** responde `/receivables`. Las facturas pendientes, el saldo y los pagos son los de
    cuentas por cobrar: billing-service real, o su mock con `VITE_MOCK_RECEIVABLES`.
  - Cada cobro hace lo que hará el backend: un `POST /invoices/{id}/payments` por medio con su importe aplicado (el
    cambio se descuenta del efectivo), con el token del usuario. Contra el backend real, esos pagos son reales.
  - Los turnos son por usuario (según el token) y viven en memoria: se pierden al recargar. Cada usuario empieza con un
    turno cerrado previo con −RD$ 150.00.
  - La hora se puede inyectar (`createCashHandlers({ now })`).
  - Con el mock activo se muestra "Datos de prueba" junto al estado de la caja.

## Pendiente en el backend (tickets)

1. **API de turnos y de cobros en caja** (billing-service o un servicio de caja), enlazada a los pagos de billing:
   cada cobro crea un pago de factura por medio y los asocia al turno.
2. **Permisos de caja**: no existen en `CompanyPermission`.
   - Propuesta: abrir, cerrar y cobrar con `PAYMENTS_CREATE` (OWNER, ADMIN, CASHIER).
   - Historial de todos: un permiso propio (p. ej. `CASH_SESSIONS_READ`: OWNER, ADMIN, ACCOUNTANT). `FINANCE_READ` no
     sirve, porque VIEWER lo tiene.
   - Sin ese permiso, `GET /cash-sessions` solo devuelve los turnos propios.
3. **Tarjeta de crédito frente a débito**: ¿se añaden `CREDIT_CARD` y `DEBIT_CARD` al método de pago, o se queda `CARD`?
4. **Facturas de contado**: nacen pagadas, así que hoy no pasan por caja. ¿Debe la caja cobrar las facturas de contado,
   es decir, emitirlas sin pago y cobrarlas en el turno?
