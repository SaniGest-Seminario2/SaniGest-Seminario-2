# Compras y gastos: contrato

El contrato oficial es [`SaniGest-Seminario-2/docs/purchase-api.md`](../../../../../SaniGest-Seminario-2/docs/purchase-api.md).
Este archivo solo recoge las notas propias del frontend.

## Notas del frontend

- **Permisos**: `model/purchasesAccess.ts` deriva qué tipos puede leer, crear o editar el usuario. Una compra (`PURCHASE`)
  exige además `PRODUCTS_READ`. Un `type` no permitido en la URL se descarta antes de pedir el listado, para evitar el 403.
- **Payload por tipo**: `model/mappers.ts#toPurchaseRequest` envía solo las propiedades del tipo. No envía `dueDate` con
  `CASH`, `ncf` con `OTRO` ni un `discountPercent` vacío.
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
