# Compras y gastos: contrato

El contrato oficial es [`SaniGest-Seminario-2/docs/purchase-api.md`](../../../../../SaniGest-Seminario-2/docs/purchase-api.md).
Este archivo solo recoge las notas propias del frontend.

## Notas del frontend

- **Permisos**: `model/purchasesAccess.ts` deriva qué tipos puede leer, crear o editar el usuario. Una compra (`PURCHASE`)
  exige además `PRODUCTS_READ`. Un `type` no permitido en la URL se descarta antes de pedir el listado, para evitar el 403.
- **Payload por tipo**: `model/mappers.ts#toPurchaseRequest` envía solo las propiedades del tipo. No envía `dueDate` con
  `CASH`, `ncf` con `OTRO` ni un `discountPercent` vacío.
- **Borrador o registro**: `model/schemas.ts#registrationIssues` añade, solo al registrar, el NCF, los costos mayores
  que 0, la fecha no futura y, de contado, el medio de pago y la cuenta (`shared-ledger/model/cashPayment.ts`). El mock usa la misma función.
- **Recepciones** (`PurchaseReceptions.tsx`, `ReceptionModal.tsx`): se propone todo lo pendiente y se envían solo los
  productos con cantidad. Tras un 409 se relee la compra y el formulario se rehace con lo que queda; tras un 504,
  "Reintentar" usa la misma `Idempotency-Key`.
- **Notas del proveedor** (`SupplierNotesTab.tsx`, `SupplierNoteModal.tsx`; [`supplier-note-api.md`](../../../../../SaniGest-Seminario-2/docs/supplier-note-api.md)):
  `model/supplierNotes.ts#notePreview` calcula el saldo y el dinero que se mueve como `Purchase.applyNote`, y solo pide medio y
  cuenta si hay dinero. Tras un 409 se relee la compra y se conserva lo escrito. Propina, selectivo y otros impuestos usan los mismos campos que la
  compra; si son 0, no se envía `taxes`.
- **Retenciones** ([reglas](../../../../../SaniGest-Seminario-2/docs/withholdings.md)): solo al registrar de contado y con acceso a
  Cuentas por pagar, que es quien puede leer las tasas. No se guardan en un borrador.
- **Otros impuestos** (`TaxesFields.tsx`, `model/taxes.ts`): el formulario pregunta el uso del ITBIS y de ahí salen
  `itbisToCost` e `itbisProportional`. Lo oculto no se envía y, si todo es 0, tampoco `taxes`.
- **Errores 400**: `shared/forms/fieldPaths.ts#toFormFieldErrors` traduce `lines[0].quantity` a `lines.0.quantity`
  (`useFieldArray`). Lo que no corresponde a un campo va al aviso general.
- **409**: se vuelve a leer el registro. Si ahora es `REGISTERED`, se avisa de que no puede editarse y se enlaza a la
  ficha. Si no, se sigue el flujo de conflicto de versión.
- **Idempotency-Key**: un UUID por formulario. Se conserva al reintentar (botón "Reintentar" tras un 504) y solo se
  renueva si el usuario cambia los datos después de un 400.
- **Importes**: la vista previa (`shared/lib/decimal.ts`, vía `model/totals.ts`) replica `PurchaseCalculator`. Después de guardar se muestran los
  totales del servidor.
- **Mock**: `src/mocks/purchases.ts` sigue el contrato real y solo se usa en los tests (`VITE_MOCK_PURCHASES=false` por
  defecto).
