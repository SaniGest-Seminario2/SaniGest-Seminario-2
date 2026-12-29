# Cuentas por cobrar y cobros: contrato

**Contrato oficial**: `docs/receivable-api.md` del backend (SaniGest-Seminario-2). Manda sobre este archivo.
Referencias: `ReceivableGatewayController.java`, `libraries/billing-contract/.../receivable.proto` y
`CompanyRolePermissions.java`.

Las pantallas van contra billing-service (`VITE_FEATURE_RECEIVABLES=true`, `VITE_MOCK_RECEIVABLES=false`).
`src/mocks/receivables.ts` simula el contrato oficial para los tests (y, con `VITE_MOCK_RECEIVABLES=true`, en el
navegador). Si el backend cambia, actualizar `model/types.ts`, el mock y estas notas en el mismo PR.

## Notas del frontend

- **Acceso** (`model/receivablesAccess.ts`): flag + `RECEIVABLES_READ` para la pantalla y el menú; `PAYMENTS_READ` para
  el historial; `PAYMENTS_CREATE` (OWNER, ADMIN, CASHIER, SELLER) para "Registrar cobro", y solo con saldo > 0. Sin
  `PAYMENTS_READ` el backend envía `payments: []`: la pantalla decide por el permiso ("No tienes acceso al historial de
  cobros"), nunca por la lista vacía. Los enlaces a `/invoices/:id` exigen `INVOICES_READ`.
- **"Hoy" lo define el servidor** (`America/Santo_Domingo`): `daysOverdue`, vencida y los tramos se muestran tal cual.
  El cálculo local de antigüedad (`model/aging.ts`) solo lo usa el mock. El cliente solo calcula hoy en esa zona para
  el valor por defecto y el máximo de "Fecha" del cobro (`shared/lib/businessDate.ts#todayIso`).
- **Listado**: búsqueda en la URL como `q` y al API como `search`; `status`, `aging`, `includePaid`, `customerId`,
  `from` y `to` en la URL. `includePaid=true` solo se envía sin `status`. `sort` no se envía (`dueDate`). Clic en un
  tramo aplica ese `aging` (otro clic lo quita).
- **Antigüedad por cliente** (`/receivables/by-customer`, `shared-ledger/AgingReportView.tsx`): cada importe abre el listado con ese
  cliente y ese tramo. "Exportar CSV" exige `REPORTS_EXPORT`, recorre las páginas y lleva la fecha `asOf` en el nombre.
- **Cuerpo del POST** (`model/schemas.ts#toPaymentRequest`): solo `amount, paymentDate, method, account, reference, notes,
  invoiceVersion` y, si el cliente retuvo, `isrWithheld` e `itbisWithheld` ([reglas](../../../../../SaniGest-Seminario-2/docs/withholdings.md)); `reference` y
  `notes` vacías van `null`. Si todo el monto es retención, no se piden ni se envían método y cuenta.
- **Respuesta del POST** `{ payment, balance, paymentStatus, invoiceVersion }`: actualiza el detalle en caché
  (`api/receivablesApi.ts#applyPayment`) y se invalidan `Receivable` (listado y `summary`), `Invoice` (ficha y listado
  de facturas) y `Customer`.
- **Idempotencia** (`RegisterPaymentModal.tsx`): una `Idempotency-Key` por apertura del modal. 504 → "Reintentar" con
  la misma clave. 409 → clave nueva y relectura del detalle: si ahora está `PAID`, se cierra el modal con "Esta
  factura ya está pagada"; si no, "La factura cambió; revisa el saldo", con el monto escrito intacto y revalidado
  contra el saldo nuevo. 400 → la clave se renueva si cambia el cuerpo.
- **Saldos iniciales** (`openingBalance`): se importan en `/receivables/import` con `RECEIVABLES_MANAGE` y `CUSTOMERS_READ` (`model/importSpec.ts`,
  columnas y reglas comunes en `shared-ledger/model/openingBalance.ts`). No enlazan a una factura y se eliminan desde la ficha mientras no
  tengan cobros.
- **Recordatorio de cobro** (`SendReminder.tsx`): exige `RECEIVABLES_MANAGE` y `CUSTOMERS_READ`, y saldo > 0. Uno al día por cuenta: el botón se
  deshabilita si `lastReminderOn` es hoy. El plan Pro y el correo del cliente los comprueba el servidor; su motivo (400) se muestra en el diálogo.
- **Recordatorios automáticos** (`AutomaticReminders.tsx`, en el listado): exige `RECEIVABLES_MANAGE`. `GET`/`PUT /receivables/reminder-schedule`; el
  `PUT` envía la lista completa de días. Sin el plan (`included: false`) solo se pueden quitar días.
- **404** del detalle (no existe, borrador, contado u otra empresa): "No es una cuenta por cobrar", con "Ver factura"
  si el id existe en facturación.
- **Mock autónomo**: facturas propias `FAC-9xxxxx` (no existen en billing-service) y clientes del mock. Con el mock
  activo se muestra "Datos de prueba" y se deshabilitan los enlaces a facturas. Fecha inyectable
  (`createReceivablesHandlers({ now })`).

## Pendiente en el backend

- Anular un cobro (`PAYMENTS_CANCEL`).
