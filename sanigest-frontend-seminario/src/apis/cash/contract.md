# Caja: contrato

El contrato oficial es [`docs/cash-api.md`](../../../../../SaniGest-Seminario-2/docs/cash-api.md) del backend
(SaniGest-Seminario-2), implementado en billing-service. Referencias: `CashSessionGatewayController.java` y
`libraries/billing-contract/src/main/proto/cash.proto`. Si algo de aquí lo contradice, manda la doc.

Las pantallas van detrás de `VITE_FEATURE_CASH=true` (encendido en `.env.example`). `VITE_MOCK_CASH=false`: el mock
(`src/mocks/cash.ts`) queda para los tests. Si el contrato cambia, actualiza `types/cash.ts`, el mock y estas notas en
el mismo PR.

## Notas del frontend

- **Acceso** (`hooks/access/cashAccess.ts`, el único sitio que lo decide; solo oculta, el servidor autoriza):
  - `PAYMENTS_CREATE` (OWNER, ADMIN, CASHIER, SELLER): abrir, cobrar, cerrar y ver los turnos propios en `/cash`.
  - `CASH_SESSIONS_READ` (OWNER, ADMIN, ACCOUNTANT): ver los turnos de todos. Sustituye a `FINANCE_READ`, que caja ya
    no usa.
  - Menú "Caja" con `PAYMENTS_CREATE` o `CASH_SESSIONS_READ`. Sin `PAYMENTS_CREATE` lleva a `/cash/sessions`, y `/cash`
    redirige allí.
  - El filtro "Cajero" de `/cash/sessions` solo aparece con `CASH_SESSIONS_READ` (sin él, el backend ignora
    `cashierId`). Sus opciones salen de los 100 turnos más recientes: ACCOUNTANT no puede leer los miembros.
  - El detalle (`/cash/sessions/:id`) ofrece "Ir a caja" si es el turno abierto del usuario. En uno ajeno, OWNER y
    ADMIN (los dos permisos) tienen "Hacer arqueo" si venció o no tiene vencimiento.
  - Las facturas pendientes exigen `RECEIVABLES_READ`.
- **`GET /current`**: el 404 ("No tienes un turno de caja abierto") es la caja cerrada, sin aviso. Otros errores (403,
  5xx) sí se muestran.
- **Detalle**: el 404 de un turno ajeno o inexistente se muestra igual, "Turno no encontrado".
- **Ventas y devoluciones en efectivo** (`CashDocuments.tsx`): `sales` y `refunds` del turno, en la página de caja y en el detalle. Cuentan en
  `expectedCash` aunque no sean cobros.
- **Listado**: del más reciente al más antiguo; no hay parámetro de orden. `size` ≤ 100.
- **Cuerpos exactos** (el backend rechaza propiedades desconocidas): `notes: null` si está vacía; `reference` solo si
  tiene valor y nunca en efectivo.
- **Cuenta**: cada medio lleva `account`, el id de la cuenta de dinero donde entra. Las respuestas no la devuelven.
- **Cobro**: "Cobrar" abre un modal (`CollectionEditor.tsx`). Mientras se envía no se puede cerrar.
- **Turno abierto**: el estado muestra la fecha y la hora de apertura; un turno puede seguir abierto desde otro día.
- **Duración** (`services/cash/sessionTime.ts`, `DurationField.tsx`): de 1 a 12 horas, 8 por defecto.
  - Que un turno venció lo dice el servidor (`expired`). El reloj del equipo solo decide cuándo avisar (15 minutos
    antes, con "Extender turno") y cuándo volver a leer `/current`.
  - Vencido: "Cobrar" se deshabilita y se pide el arqueo. Si vence con un cobro a medias, el 409 cierra el modal y lo
    explica.
  - `extend` no lleva `Idempotency-Key`. Tras un 504 se relee el turno y se pide revisar el vencimiento.
- **Cambio** (`services/cash/cashMath.ts`): mismas reglas que `CashPolicy.split`. `appliedByTender` descuenta el cambio del
  **último** medio en efectivo. Tras cobrar, el recibo muestra los importes del servidor.
- **Recibo**: el número es `RCJ-…`. Cada medio con `paymentId` muestra su cobro de factura `REC-…`, leído del
  historial de la cuenta por cobrar.
- **Idempotencia**: cada editor de cobro y cada apertura del diálogo de turno tienen su clave.
  - 504: "Reintentar" con la misma clave.
  - 409: clave nueva y relectura de `/current` y de la factura. Si el turno ya no está abierto, vuelve a "Caja cerrada"
    con un aviso. Si la factura quedó saldada, se cierra el modal con "Esta factura ya fue saldada". Si no, el editor
    sigue con las versiones y el saldo nuevos.
  - 409 al abrir: se lee `/current` y, si hay turno abierto (otra pestaña), se muestra ese turno.
  - 400: la clave se renueva si cambia el cuerpo.
- **Tras un cobro**: la respuesta (`session`, `invoice`) se aplica a la caché del turno, de la cuenta por cobrar
  (detalle y filas) y de la factura (ficha y filas). Luego se invalidan `CashSession`, `Receivable` (listado, detalle,
  `summary` y los `REC-` del historial), `Invoice` y `Customer`.
- **Tarjeta**: el backend solo tiene `CARD`; una sola opción, "Tarjeta".
- **Mock** (`src/mocks/cash.ts`): solo simula los turnos. Las facturas y los pagos son los de cuentas por cobrar (su
  mock en los tests): cada cobro hace un `POST /invoices/{id}/payments` por medio con importe aplicado. Turnos por
  usuario (token), uno cerrado previo por usuario y otro de "Luisa Gómez" por empresa. `readAll` simula
  `CASH_SESSIONS_READ`. Hora inyectable (`now`).

## Preguntas abiertas

1. **Tarjeta de crédito frente a débito**: ¿se añaden `CREDIT_CARD` y `DEBIT_CARD`, o se queda `CARD`?
