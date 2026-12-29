# API de caja y cobros (Billing Service)

Pantallas del frontend: `/cash` (turno abierto, cobro de facturas, arqueo y cierre) y `/cash/sessions` (historial de
turnos y su detalle).

## Modelo

Un **turno de caja** (`cash_sessions`, número `CAJ-000001` por empresa) pertenece a un cajero y está `OPEN` o
`CLOSED`. Cada cajero tiene como mucho un turno abierto por empresa (índice parcial `uk_cash_sessions_one_open`).

Al abrir se indica la **duración**, de 1 a 12 horas, que fija `expiresAt`. Al cumplirse, el turno está **vencido**
(`expired: true`):

- Sigue `OPEN` y es el turno actual del cajero: hay que hacer el arqueo antes de abrir otro. No se cierra solo, porque
  el arqueo exige contar el efectivo.
- No admite cobros ni extensiones (409). Repetir con su clave un cobro ya hecho sigue devolviendo ese cobro.
- `expired` se calcula con la hora del servidor en cada lectura; no hay tarea programada ni otro valor de `status`.

Antes de vencer, su cajero puede extenderlo, sin pasar de 12 horas desde ese momento. Los turnos abiertos antes de
pedir la duración tienen `expiresAt: null` y no vencen.

Un **cobro en caja** (`cash_collections`, número `RCJ-000001`) salda una cuenta por cobrar con 1 a 5 medios de pago
(`tenders`). En la misma transacción crea un **cobro de factura** (`invoice_payments`, `REC-…`, ver
[receivable-api.md](receivable-api.md)) por cada medio que aplica importe. Esos cobros bajan el `balance` de la
factura, aparecen en su historial y tienen `tenders[].paymentId`.

- `received` es la suma de los medios, `applied = min(received, saldo)` y `change = received − applied`.
- El cambio sale del efectivo, empezando por el último medio en efectivo. Si supera el efectivo recibido, el cobro se
  rechaza con 400.

Las **facturas de contado en efectivo** que el cajero emite con su turno abierto, y lo que devuelve en efectivo con una
[nota de crédito](credit-note-api.md), también cuentan en su turno (`invoices.cash_session_id`, `credit_notes.cash_session_id`). No
crean un cobro. Sin turno abierto se registran igual, pero solo entran a la cuenta de dinero. Un turno vencido sigue contándolas
hasta su arqueo: ese dinero está en la gaveta.

Un **cobro en efectivo hecho desde Cuentas por cobrar** ([receivable-api.md](receivable-api.md)) también cuenta en el turno de quien lo
registra, como un cobro en caja (`RCJ-…`) de un solo medio y por lo que entró, sin lo retenido. No cuenta si su fecha es anterior a la
apertura, ni los demás medios.

El turno lleva totales acumulados:

| Total | Cálculo |
|---|---|
| `collected` | Suma de `applied` |
| `cash` | Efectivo recibido |
| `cashChange` | Cambio entregado |
| `netCash` | `cash − cashChange` |
| `otherMethods` | Lo recibido por otros medios |
| `cashSales` | Efectivo de las facturas de contado emitidas en el turno |
| `cashRefunds` | Efectivo devuelto con notas de crédito en el turno |
| `expectedCash` | `openingFloat + netCash + cashSales − cashRefunds` |
| `count` | Número de cobros |

Al cerrar, `difference = countedCash − expectedCash` (negativa si falta efectivo). Si la diferencia no es cero,
`notes` es obligatoria.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC CashSessionService──▶ billing-service ──▶ PostgreSQL (cash_sessions,
                   (forma)                                       │                   cash_collections, cash_collection_tenders,
                                                                 │                   cash_sequences, invoices, invoice_payments)
                                                                 ├─ user-service     GetCurrentUser (nombre del cajero)
                                                                 └─ company-service  CheckPermissions
```

Sigue el mismo patrón que [receivable-api.md](receivable-api.md):

- `CashSessionFacade` autoriza fuera de la transacción.
- `CashSessionService @Transactional` bloquea con `FOR UPDATE` primero el turno y luego la factura, siempre en ese
  orden. Después valida y escribe.

Piezas:

- Contrato: `libraries/billing-contract/src/main/proto/cash.proto`.
- Cliente: `libraries/grpc-communication/.../billing/CashSessionServiceClient`.
- Matriz service-auth: gateway → `sanigest.billing.v1.CashSessionService/*` en `config-data/billing-service.yml`.
- Esquema: `db/cash.sql`. Contiene:
  - la secuencia;
  - los índices únicos de número, de turno abierto y de `Idempotency-Key`;
  - las FK a `invoices` e `invoice_payments`;
  - los checks de importes.

## Permisos

| Acción | Permiso | Roles |
|---|---|---|
| Abrir, cobrar, cerrar y ver los turnos propios | `PAYMENTS_CREATE` | OWNER, ADMIN, CASHIER, SELLER |
| Arqueo del turno de otro cajero, si venció o no tiene vencimiento | `PAYMENTS_CREATE` y `CASH_SESSIONS_READ` | OWNER, ADMIN |
| Ver los turnos de todos los cajeros (`/cash/sessions`, filtro `cashierId`) | `CASH_SESSIONS_READ` (nuevo) | OWNER, ADMIN, ACCOUNTANT |

Sin `CASH_SESSIONS_READ`, el listado y el detalle se limitan a los turnos del usuario y `cashierId` se ignora. Un
turno ajeno responde 404, como uno inexistente. Solo el dueño del turno puede cobrar en él o
extenderlo. `closedBy` guarda quién hizo el arqueo.

## Endpoints

Todas exigen `Authorization: Bearer <JWT>` y responden con el sobre `ApiResponse`. Las escrituras exigen
`Idempotency-Key` (UUID): con la misma clave, la respuesta repite el resultado original. La excepción es `extend`, donde
`version` impide sumar las horas dos veces. Dinero como string con 2
decimales. Los cuerpos rechazan propiedades desconocidas (400).

| Método y ruta | Respuesta |
|---|---|
| `GET /companies/{companyId}/cash-sessions/current` | 200 con el turno abierto del usuario, o 404 (`No tienes un turno de caja abierto`) |
| `GET /companies/{companyId}/cash-sessions?status=&from=&to=&cashierId=&page=&size=` | Página de turnos, del más reciente al más antiguo |
| `GET /companies/{companyId}/cash-sessions/{sessionId}` | Turno más `collections[]`, `sales[]` y `refunds[]` (`{ invoiceId, number, customerName, amount }`; en `refunds`, `number` es la nota e `invoiceId` su factura) |
| `POST /companies/{companyId}/cash-sessions` | 201 |
| `POST /companies/{companyId}/cash-sessions/{sessionId}/extend` | 200 |
| `POST /companies/{companyId}/cash-sessions/{sessionId}/close` | 200 |
| `POST /companies/{companyId}/cash-sessions/{sessionId}/collections` | 201 |

Parámetros del listado:

- `status`: `OPEN` (incluye los vencidos) o `CLOSED`.
- `from` y `to`: `AAAA-MM-DD` sobre la fecha de apertura en `America/Santo_Domingo`.
- `page`: base 0.
- `size`: máximo 100.

Cuerpos:

```jsonc
// POST /cash-sessions
{ "openingFloat": "500.00", "durationHours": 8 }

// POST /cash-sessions/{id}/extend
{ "hours": 2, "version": 4 }

// POST /cash-sessions/{id}/close
{ "countedCash": "2124.00", "notes": null, "version": 4 }

// POST /cash-sessions/{id}/collections
{
  "invoiceId": "…", "invoiceVersion": 3, "sessionVersion": 4, "notes": null,
  "tenders": [
    { "method": "CASH", "account": "<id>", "amount": "2000.00" },
    { "method": "CARD", "account": "<id>", "amount": "1000.00", "reference": "4412" }
  ]
}
```

`tenders[].account`: la [cuenta de dinero](movement-api.md#cuentas-de-dinero) activa donde entra ese medio, obligatoria.

Respuesta del cobro:

```json
{
  "collection": {
    "id": "…", "number": "RCJ-000001", "invoiceId": "…", "invoiceNumber": "FAC-000001",
    "customerName": "…", "received": "3000.00", "applied": "2624.00", "change": "376.00",
    "tenders": [ { "method": "CASH", "amount": "2000.00", "reference": null, "paymentId": "…" } ],
    "notes": null, "createdAt": "…"
  },
  "invoice": { "balance": "0.00", "paymentStatus": "PAID", "invoiceVersion": 4 },
  "session": { "totals": { "…": "…" }, "version": 5 }
}
```

## Errores

| Código | Caso |
|---|---|
| 400 | Forma inválida, duración fuera de 1 a 12 horas, extensión a más de 12 horas de ahora, el excedente supera el efectivo (`tenders: …`), o falta `notes` con una diferencia distinta de cero (`notes: Explica la diferencia del arqueo`) |
| 403 | Sin el permiso necesario |
| 404 | Turno inexistente o ajeno, o la factura no es una cuenta por cobrar de la empresa |
| 409 | Ya hay un turno abierto, el turno está cerrado, venció (al cobrar o extender) o cambió (`sessionVersion`/`version`), el turno de otro cajero sigue vigente (al cerrar), el turno no tiene vencimiento (al extender), la factura ya está pagada o cambió (`invoiceVersion`) |

Diferencia con la propuesta inicial del frontend: el recibo del cobro en caja usa su propio correlativo `RCJ-`. Los
`REC-` son los cobros de factura que crea.
