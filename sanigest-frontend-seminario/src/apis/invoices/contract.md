# Facturación: contrato

**Contrato oficial**: `docs/invoice-api.md` del backend (SaniGest-Seminario-2), que incluye la sección de clientes.
Manda sobre este archivo. Referencias: `InvoiceGatewayController.java`, `CustomerGatewayController.java`,
`libraries/billing-contract/.../invoice.proto` y `CompanyRolePermissions.java`.

Las pantallas van contra billing-service (`VITE_FEATURE_INVOICES=true`, `VITE_MOCK_INVOICES=false`).
`src/mocks/invoices.ts` simula el contrato oficial para los tests (y, con `VITE_MOCK_INVOICES=true`, en el
navegador). Si el backend cambia, actualizar `types/invoices.ts`, el mock y estas notas en el mismo PR.

## Notas del frontend

- **Permisos** (`hooks/access/invoicesAccess.ts`): leer exige `INVOICES_READ`. Crear, editar y emitir un borrador exigen
  `INVOICES_CREATE` (no existe `INVOICES_UPDATE`) más `CUSTOMERS_READ` y `PRODUCTS_READ`. Con `INVOICES_CREATE` pero
  sin alguno de esos dos, "+ Nueva factura" y "Editar" se ocultan y una nota explica el motivo.
- **Listado**: el campo de búsqueda va en la URL como `q` y al API como `search` ("Buscar número, NCF o cliente").
  `sort` no se envía (el servidor usa `-issueDate`). Los indicadores muestran `summary` del filtro; con
  `status=DRAFT` llegan en cero y se atenúan con la nota "Los borradores no suman". No hay columna NCF: las filas
  del listado no traen `ncf` (ver diferencias).
- **Cliente** (`components/customers/CustomerPicker.tsx`): listado real con `status=ACTIVE`, `size=20`,
  `sort=name,asc` y `q` con debounce. Cada opción muestra el nombre y el RNC o la cédula formateados. La búsqueda
  distingue acentos (limitación de customer-service; pendiente en el backend).
- **Vencimiento propuesto**: `issueDate` + `defaultCreditTermDays` de la configuración de la empresa. Los clientes
  aún no tienen `creditTermDays`.
- **ITBIS por defecto**: el del producto (su ficha, `taxRate` y `taxExempt`) o, si no se puede leer,
  `itbisRate` de la configuración. Cuatro opciones: 18%, 16%, 0% y Exento. Exento envía `itbisRate: "0.00"` +
  `itbisExempt: true`; 0% no envía `itbisExempt`.
- **Tipo de comprobante**: se ofrecen los de `enabledReceiptTypes` (todos si está vacía) y se propone el habitual del cliente (su ficha). Al
  elegir régimen especial, las líneas pasan a 0 %; al volver, recuperan la tasa del producto.
- **Payload** (`services/invoices/invoiceMappers.ts#toInvoiceRequest`): nunca envía `ncf`; no envía `dueDate` con `CASH`, ni `notes`
  vacías, ni un `discountPercent` vacío.
- **Borradores con datos inactivos**: si el cliente o un producto guardados ya no están activos (o ya no existen), el
  formulario muestra el nombre guardado y avisa de que hay que cambiarlo antes de emitir.
- **Contado** (`services/shared-ledger/cashPayment.ts`, común con compras): emitir exige medio de pago y cuenta, y
  referencia con transferencia o cheque. Un borrador puede dejarlos. Con crédito no se muestran ni se envían.
- **Datos para el 607** (`services/shared-ledger/addedTaxes.ts`, común con compras): `incomeType` se envía siempre; `taxes`, solo si la
  casilla está marcada y alguno tiene importe. La factura debe tener un importe sin ITBIS mayor que 0.
- **Emitir**: la fecha de emisión no puede ser futura; un borrador sí la admite.
- **Errores 400**: `shared/forms/fieldPaths.ts#toFormFieldErrors` traduce `lines[0].quantity` a `lines.0.quantity`;
  `lines.N.itbis` del formulario corresponde a `itbisRate`/`itbisExempt`. La secuencia de NCF agotada o vencida
  llega en `receiptType` y se muestra en "Tipo de comprobante", sin reintentar.
- **409** (enmascarado): se relee la factura. Si ya está `ISSUED`: "Esta factura ya fue emitida y no puede editarse"
  con el enlace a la ficha. Si no, el flujo de conflicto de versión ("Cargar la versión actual").
- **504**: sin reintento automático. "Reintentar" repite el alta con la misma `Idempotency-Key`
  (`hooks/common/useIdempotencyKey.ts`), que solo se renueva si cambian los datos tras un 400.
- **Importes**: la vista previa usa `shared/lib/decimal.ts` (HALF_UP por línea, como `InvoiceCalculator`). La ficha y
  un borrador sin cambios muestran los importes del servidor tal cual.

- **Notas de crédito** (`services/invoices/creditNotes.ts`; docs/credit-note-api.md del backend): el formulario numera las líneas de la
  factura y el servidor las enviadas; `CreditNoteModal` traduce los errores por campo. "Anulada" = `credited` igual al total.
  La vista previa reparte `taxes` en proporción al importe, como el servidor (`creditedTaxes`).

## Diferencias encontradas entre la doc y el backend o el frontend

- Las filas del listado (`InvoiceSummary`) no traen `ncf`: aunque se busca por NCF, no se puede mostrar la columna.
- `InvoiceCalculatorTest` usa un precio de 3 decimales (`33.335`) que el API rechaza (`unitPrice` ≤ 2). La vista
  previa redondea el precio a centavos antes de multiplicar; con datos válidos los resultados coinciden.
- La ficha de clientes es "el mismo cuerpo que el alta": sin `version` ni `outstandingBalance`, y el gateway omite los
  campos vacíos en lugar de enviarlos como `null` (`CustomerGatewayControllerTest`: `secondaryPhone` no existe).
