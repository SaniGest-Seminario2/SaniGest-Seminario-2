# Cuentas por pagar y pagos a proveedores: contrato

**Contrato oficial**: `docs/payable-api.md` del backend (SaniGest-Seminario-2). Manda sobre este archivo.
Referencias: `PayableGatewayController.java`, `libraries/purchasing-contract/.../payable.proto` y
`CompanyRolePermissions.java`.

Las pantallas van contra purchasing-service (`VITE_FEATURE_PAYABLES=true`, `VITE_MOCK_PAYABLES=false`).
`src/mocks/payables.ts` simula el contrato oficial para los tests (y, con `VITE_MOCK_PAYABLES=true`, en el
navegador). Si el contrato cambia, actualizar `types/payables.ts`, el mock y este archivo en el mismo PR.

## Modelo

Una **cuenta por pagar** es una compra, un gasto o un activo **registrado a crédito** (`status=REGISTERED`,
`paymentCondition=CREDIT`) en purchasing-service. Las de contado nacen pagadas y los borradores no cuentan. Cada
**pago** es inmutable, con número `PAG-000001` correlativo por empresa, y baja el `balance` del registro:
`paymentStatus` pasa de `PENDING` a `PARTIAL` y a `PAID`, y la `version` de la compra sube. Purchasing es el único
dueño de `balance` y `paymentStatus`. "Hoy" lo define el servidor (`America/Santo_Domingo`): `daysOverdue`, vencida y
los tramos llegan calculados.

## `GET /companies/{companyId}/payables`

Parámetros (todos opcionales):

| Parámetro | Valores |
| --- | --- |
| `search` | número, factura del proveedor, NCF, proveedor o concepto (≤ 100) |
| `status` | `PENDING`, `PARTIAL`, `PAID`, `OVERDUE` |
| `aging` | `CURRENT`, `D1_30`, `D31_60`, `D61_90`, `D90_PLUS` |
| `type` | `PURCHASE`, `EXPENSE`, `ASSET` |
| `supplierId` | UUID |
| `from`, `to` | `AAAA-MM-DD`, sobre `dueDate` |
| `includePaid` | `true` para incluir las pagadas cuando no hay `status` |
| `sort` | `dueDate` (por defecto), `-dueDate`, `-balance` |
| `page`, `size` | 0…, 1–100 (20) |

Respuesta: `{ items, page, size, totalElements, totalPages, summary }`.

- Fila: `purchaseId, purchaseNumber, type, concept, lineCount, supplierId, supplierName, supplierInvoiceNumber, ncf,
  documentDate, dueDate, total, paid, balance, paymentStatus, daysOverdue, openingBalance`.
- `summary` sobre todo el filtro: `outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus, paidInRange`.
  `paidInRange` suma los pagos con `paymentDate` entre `from` y `to` de las cuentas que cumplen la búsqueda, el tipo
  y el proveedor.
- El servidor filtra por tipo según `PURCHASES_READ` (compras y activos) y `EXPENSES_READ` (gastos), como el listado
  de compras.

## `GET /companies/{companyId}/payables/{purchaseId}`

Los campos de la fila, `purchaseVersion` y `payments[]` (`id, number, amount, paymentDate, method, reference, notes,
createdBy, createdAt, isrWithheld, itbisWithheld, net, withholding`) y `withholdable`. **404** si no existe, es borrador, es de contado o es de otra empresa.

## `POST /companies/{companyId}/purchases/{purchaseId}/payments`

Cabecera `Idempotency-Key` (UUID, obligatoria). Cuerpo, solo:

```json
{ "amount": "500.00", "paymentDate": "2026-12-23", "method": "TRANSFER", "account": "<id de la cuenta>", "reference": "TRX-1", "notes": null, "purchaseVersion": 3 }
```

- `account`: id de la cuenta de dinero, obligatoria.
- `method`: `CASH | TRANSFER | CARD | CHECK`. `reference` obligatoria con `TRANSFER` y `CHECK`, ≤ 50; `notes` ≤ 500.
- `withholding` (opcional): `isrConcept, isrBase, itbisConcept, itbisBase`; `amount` incluye lo retenido ([reglas](../../../../../SaniGest-Seminario-2/docs/withholdings.md)).
- `amount` > 0 y ≤ saldo; `paymentDate` ≥ `documentDate` y ≤ hoy.
- **201** `{ payment, balance, paymentStatus, purchaseVersion }`. La misma clave devuelve el primer resultado.
- **409** si está pagada o `purchaseVersion` no es la vigente (mensaje enmascarado, igual que en cobros).
- **400** validación (`campo: mensaje`), **403**, **404**, **503** y **504** como en cobros.

## Permisos

- Pantalla, indicadores e historial: `PAYABLES_READ` (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT, VIEWER).
- Registrar pago: `PAYABLES_MANAGE` (OWNER, ADMIN, ACCOUNTANT). No existe un `PAYMENTS_*` del lado de proveedores.
- Además, cada registro exige la lectura de su tipo (`PURCHASES_READ` o `EXPENSES_READ`): el listado solo trae los
  tipos legibles y la ficha de un tipo no legible responde 403.

## Notas del frontend

- **Acceso** (`hooks/access/payablesAccess.ts`): flag + `PAYABLES_READ` para la pantalla y el menú; `PAYABLES_MANAGE` para
  "Registrar pago", y solo con saldo > 0. El filtro Tipo solo ofrece los tipos legibles; un `type` no legible en la URL
  se ignora. "Ver compra" (`/purchases/:id`) exige el flag de compras y el permiso de lectura del tipo.
- **Saldos iniciales** (`openingBalance`): se importan en `/payables/import` con `PAYABLES_MANAGE` (`services/payables/payableImport.ts`, columnas y reglas
  comunes en `services/shared-ledger/openingBalance.ts`). No enlazan a una compra y se eliminan desde la ficha mientras no tengan pagos.
- **Listado**: búsqueda en la URL como `q` y al API como `search`; `status`, `aging`, `type`, `includePaid`,
  `supplierId`, `from` y `to` en la URL. `includePaid=true` solo se envía sin `status`. `sort` no se envía.
- **Antigüedad por proveedor** (`/payables/by-supplier`, `shared-ledger/AgingReportView.tsx`): cada importe abre el listado con ese
  proveedor y ese tramo. "Exportar CSV" exige `REPORTS_EXPORT`, recorre las páginas y lleva la fecha `asOf` en el nombre.
- **Retenciones** (`components/shared-ledger/WithholdingFields.tsx`, `services/shared-ledger/withholding.ts`): las tasas vienen de
  `GET /withholding-rates` y se aplica la vigente en la fecha del pago. Lo calculado es una vista previa; vale lo del servidor.
- **Respuesta del POST**: actualiza el detalle en caché (`api/payablesApi.ts#applySupplierPayment`) e invalida
  `Payable` (listado y `summary`), `Purchase` (ficha y listado de compras) y `Supplier` ("Balance pendiente").
- **Idempotencia y errores**: el modal es el de Cobrar (`components/shared-ledger/PaymentModal.tsx`). 504 → "Reintentar"
  con la misma clave; 409 → clave nueva y relectura: si ahora está `PAID`, se cierra con "Esta compra ya está pagada".
- **Mock autónomo**: compras propias `CMP-9xxxxx` y proveedores del mock; badge "Datos de prueba" y enlaces a compras
  deshabilitados. Fecha inyectable (`createPayablesHandlers({ now })`).

## Pendiente en el backend

- Anular un pago y el estado de cuenta por proveedor.
