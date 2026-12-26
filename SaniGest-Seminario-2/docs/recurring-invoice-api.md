# API de facturas recurrentes (Billing Service)

Pantallas del frontend, dentro de Facturación: `/invoices/recurring` (listado), `/invoices/recurring/new`,
`/invoices/recurring/{id}` (ficha) y `/invoices/recurring/{id}/edit`.

Una factura recurrente es una plantilla para igualas, alquileres y mensualidades: en cada fecha crea un **borrador** de
factura. No lo emite: el NCF, el cobro y las existencias los confirma una persona al emitirlo.

## Reglas

- **Frecuencia**: `MONTHLY`, `BIMONTHLY` (cada 2 meses), `QUARTERLY`, `SEMIANNUAL` o `ANNUAL`.
- **Fechas**: `nextDate` es la fecha del próximo borrador y fija el día del mes. En un mes que no tiene ese día se usa el
  último, y después se vuelve al acordado (31 de enero, 28 de febrero, 31 de marzo). `endDate`, opcional, es la última fecha
  posible.
- **Precio**: el del catálogo al guardar. Se mantiene en cada borrador hasta que se edita la plantilla. Cambiar la plantilla
  no toca los borradores ya creados.
- **El borrador** lleva la fecha programada, las mismas líneas y observaciones, crédito fiscal si el cliente tiene RNC o
  cédula, y el pago según `creditDays` (0 = contado). Al editarlo o emitirlo conserva los precios que ya tiene; un producto
  que se agregue usa el del catálogo.
- Emitir comprueba lo de siempre: cliente y productos activos, existencias, mes abierto y límite del plan.
- **Pausa**: no crea nada. Al reanudar se saltan las fechas que pasaron.

| De | A | Cómo |
|---|---|---|
| `ACTIVE` | `PAUSED` | Pausar |
| `PAUSED` | `ACTIVE` (o `FINISHED`, si ya pasó el fin) | Reanudar |
| `ACTIVE` | `FINISHED` | La siguiente fecha pasa de `endDate` |
| `FINISHED` | `ACTIVE` | Editar con otra fecha |

## Creación de los borradores

`RecurringInvoiceScheduler` busca cada minuto (`billing.recurring.check-interval`) las activas cuya fecha llegó, en hora de
Santo Domingo. Cada borrador y el avance de la fecha van en una transacción, con bloqueo de fila: dos instancias no crean dos.
Si el servicio estuvo caído, al volver crea uno por cada fecha perdida. Una que falla se registra en el log y se reintenta sin
detener a las demás. `billing.recurring.enabled=false` apaga la tarea.

La tarea no tiene usuario, así que no consulta el cliente ni el catálogo: por eso guarda el precio y el nombre. Los borradores
quedan a nombre de quien creó la plantilla.

## Permisos

Los de facturas, sin permisos nuevos: `INVOICES_READ` para consultar e `INVOICES_CREATE` para todo lo demás. Guardar exige
además `CUSTOMERS_READ` y `PRODUCTS_READ`. Ver [company-rbac.md](company-rbac.md).

## Endpoints

Base: `/companies/{companyId}/recurring-invoices`. Respuestas con el envoltorio `{ success, message, data }`.

| Método | Ruta | Cuerpo | Éxito |
|---|---|---|---|
| `GET` | `/?search=&status=&page=&size=` | | 200 + página, de la más reciente a la más antigua |
| `GET` | `/{id}` | | 200 + ficha |
| `POST` | `/` (cabecera `Idempotency-Key: <UUID>`) | `customerId`, `frequency`, `nextDate`, `endDate?`, `creditDays?`, `notes?`, `incomeType?`, `lines` | 201 + ficha |
| `PUT` | `/{id}` | El del alta + `version` | 200 + ficha |
| `PUT` | `/{id}/status` | `status` (`PAUSED` o `ACTIVE`), `version` | 200 + ficha |

- `incomeType` pasa a cada borrador: `RENTAL` para un alquiler, por ejemplo.
- `lines` y los importes son los de [invoice-api.md](invoice-api.md#cuerpo-de-escritura). `nextDate` es hoy o después, y
  `endDate` no es anterior a `nextDate` (400 en su campo). `creditDays` va de 0 a 365.
- 409 si `version` no es la vigente o el estado no admite la operación. Crear un borrador también cambia la versión.
- La ficha trae `lastInvoice: { id, number }`, el último borrador creado, y `nextDate: null` si terminó. La ficha de la
  factura trae `recurringInvoiceId`, o `null`.

## Dónde está

- Contrato: `libraries/billing-contract/src/main/proto/recurring_invoice.proto`; cliente:
  `libraries/grpc-communication/.../billing/RecurringInvoiceServiceClient`.
- billing-service: `RecurringInvoiceFacade` (permisos, cliente y catálogo) → `RecurringInvoiceService` (transacción) →
  `RecurringInvoice`. Tablas `recurring_invoices` y `recurring_invoice_lines` (`db/recurring-invoices.sql`).

## Pendiente

- Avisar por correo o en la campana de que hay borradores nuevos por revisar.
- Dejar de crear borradores en las empresas con la suscripción vencida: hoy se siguen creando, aunque no se puedan emitir.
