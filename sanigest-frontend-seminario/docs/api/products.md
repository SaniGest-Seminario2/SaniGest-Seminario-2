# Productos y servicios: contrato (listado, resumen, alta, ficha y edición)

> **Estado.** **Implementado** en catalog-service y el gateway (ver `docs/product-api.md` del backend). Todo está detrás
> de `VITE_FEATURE_PRODUCTS` (encendido por defecto). `src/mocks/products.ts` simula el contrato en los tests y, con
> `VITE_MOCK_PRODUCTS=true` y `npm run dev`, en el navegador.
> Si el backend cambia algo, actualizar este documento y `src/features/products/model/types.ts` en el mismo PR.

Sigue las convenciones de [proveedores](suppliers.md): ruta bajo `/companies/{companyId}`, respuesta `ApiResponse`,
`400` con `campo: mensaje; ...`, autorización en company-service y `409` sin motivo.

## Endpoints

| Método | Ruta | Éxito | Permiso |
|---|---|---|---|
| `GET` | `/companies/{companyId}/products` | 200 → `Page<ProductListItem>` | `PRODUCTS_READ` |
| `GET` | `/companies/{companyId}/products/summary` | 200 → `ProductSummary` | `PRODUCTS_READ` |
| `POST` | `/companies/{companyId}/products` | 201 → `ProductDetail` | `PRODUCTS_CREATE` |
| `POST` | `/companies/{companyId}/products/import` | 200 → `{newCount, existingRows}`; ver `docs/product-api.md` del backend | `PRODUCTS_CREATE` |
| `GET` | `/companies/{companyId}/products/{id}` | 200 → `ProductDetail` | `PRODUCTS_READ` |
| `PUT` | `/companies/{companyId}/products/{id}` | 200 → `ProductDetail` | `PRODUCTS_UPDATE` |
| `GET` | `/companies/{companyId}/products/{id}/kardex` | 200 → página de movimientos con saldos | `INVENTORY_READ` |
| `GET` | `/companies/{companyId}/products/{id}/kardex/export` | 200 → CSV | `INVENTORY_READ` y `REPORTS_EXPORT` |
| `POST` | `/companies/{companyId}/inventory/revaluations` | 201 → `StockRevaluation` | `INVENTORY_MANAGE` y `PRODUCTS_COST_READ` |

`PRODUCTS_READ` lo tienen todos los roles; `PRODUCTS_CREATE` y `PRODUCTS_UPDATE`, OWNER, ADMIN y PURCHASING_MANAGER.

## Tipos

```ts
type ProductType = 'PRODUCT' | 'SERVICE';
type StockStatus = 'AVAILABLE' | 'AT_MINIMUM' | 'LOW' | 'OUT_OF_STOCK';

type ProductInput = {
  type: ProductType;
  name: string;                    // obligatorio, ≤ 200
  sku?: string;                    // ≤ 50, único por empresa; si falta, lo genera el servidor
  category?: ProductCategory;      // debe corresponder al tipo
  barcode?: string;                // ≤ 50, solo PRODUCT
  unit: ProductUnit;               // debe corresponder al tipo
  description?: string;            // ≤ 1000
  cost: string;                    // sin ITBIS, ≥ 0, 2 decimales
  price: string;                   // sin ITBIS, ≥ 0, 2 decimales
  taxRate: '18.00' | '16.00' | '0.00';
  taxExempt?: boolean;             // exento: solo con 0.00; sin ella, 0.00 es gravado al 0 %
  trackInventory: boolean;         // siempre false en SERVICE
  minStock?: string;               // minStock, maxStock y location: solo si trackInventory
  maxStock?: string;               // ≥ minStock
  location?: string;               // ≤ 150
  mainSupplierId?: string;
  status: 'ACTIVE' | 'INACTIVE';
  availableForSale: boolean;
  availableForPurchase: boolean;
};

type CreateProductRequest = ProductInput & { initialStock?: string; warehouseId?: string };  // "0" y el almacén principal si faltan
type UpdateProductRequest = ProductInput & { version: number };

type ProductDetail = ProductInput & {
  id: string; companyId: number; sku: string; version: number;
  finalPrice: string; grossProfit: string; grossMargin: string | null;   // calculados en el servidor
  currentStock: string | null; stockStatus: StockStatus | null; stockValue: string | null;
  mainSupplierName: string | null;
  createdBy: string; createdAt: string | null; updatedAt: string | null;
};

type ProductListItem = Pick<ProductDetail, 'id' | 'sku' | 'name' | 'type' | 'category' | 'cost' | 'price'
  | 'minStock' | 'currentStock' | 'stockStatus' | 'status'>;

type ProductSummary = { total: number; products: number; services: number; lowOrOutOfStock: number };
```

En las respuestas, los opcionales sin valor son `null`.

### Categorías y unidades (listas fijas)

| Tipo | Categorías | Unidades |
|---|---|---|
| `PRODUCT` | `OFFICE_SUPPLIES` Materiales de oficina · `TECHNOLOGY` Tecnología · `MERCHANDISE` Mercancías · `FOOD_AND_BEVERAGES` Alimentos y bebidas · `OTHER` Otros | `UNIT` Unidad · `BOX` Caja · `PACKAGE` Paquete · `POUND` Libra · `KILOGRAM` Kilogramo · `LITER` Litro · `METER` Metro |
| `SERVICE` | `CONSULTING` Consultoría · `MAINTENANCE` Mantenimiento · `PROFESSIONAL_SERVICES` Servicios profesionales · `OTHER` Otros | `SERVICE` Servicio · `HOUR` Hora · `DAY` Día · `MONTH` Mes · `PROJECT` Proyecto |

## Listado y resumen

| Parámetro | Valores | Por defecto |
|---|---|---|
| `page` | 0–10000 (base 0) | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 caracteres. Nombre, SKU o etiqueta de la categoría, sin distinguir mayúsculas ni acentos | — |
| `type` | `PRODUCT`, `SERVICE` | todos |
| `stockStatus` | `AVAILABLE`, `AT_MINIMUM`, `LOW`, `OUT_OF_STOCK`. Excluye lo que no controla existencias | todos |
| `status` | `ACTIVE`, `INACTIVE` (la pantalla aún no lo ofrece) | todos |
| `withoutCost` | `true`: solo los que tienen existencias valoradas en 0.00. Exige `PRODUCTS_COST_READ` | `false` |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

El resumen cuenta toda la empresa, sin filtros. `lowOrOutOfStock` incluye los que están **en el mínimo**, como el
indicador de la maqueta (`stock <= mínimo`).

## Reglas

- **Dinero y cantidades viajan como string.** El dinero, con 2 decimales. Las cantidades, sin ceros sobrantes
  (`"120"`, `"2.5"`) y con hasta 4 decimales. El límite de la empresa (`general.quantityDecimals`) lo aplica el formulario,
  no el servidor; usa 2 si no puede leerla (solo OWNER, ADMIN y ACCOUNTANT tienen `COMPANY_SETTINGS_READ`).
- **Cálculos**, con redondeo HALF_UP a 2 decimales: `finalPrice` = precio × (1 + ITBIS); `grossProfit` = precio − costo
  (puede ser negativo); `grossMargin` = beneficio / precio × 100, o `null` con precio 0; `stockValue` = existencias ×
  costo. Vender por debajo del costo se permite.
- **Estado de stock**: 0 → `OUT_OF_STOCK`; menor que el mínimo → `LOW`; igual → `AT_MINIMUM`; mayor → `AVAILABLE`. Sin
  mínimo se compara con 0. Sin control de inventario, `currentStock`, `stockStatus` y `stockValue` son `null`.
- **Existencias**: `initialStock` y `warehouseId`, el almacén donde entra, solo se aceptan en el `POST`. Después solo cambian con movimientos de inventario. Al
  activar el control en un artículo existente, parte de 0.
- **Historial**: `GET /products/{id}/stock-movements?page&size` (`INVENTORY_READ`), del más reciente al más antiguo:
  `{id, kind, quantity, stockAfter, documentId, documentNumber, occurredAt, reason, notes, lots}`. `quantity` lleva signo; `kind` es
  `INITIAL`, `OPENING`, `PURCHASE`, `SALE`, `CUSTOMER_RETURN`, `SUPPLIER_RETURN`, `ADJUSTMENT`, `REVALUATION`, `TRANSFER_OUT`
  o `TRANSFER_IN`. `reason` y `notes` solo vienen en un ajuste.
- **Ajuste y conteo físico**: `POST /products/stock-adjustments` (`INVENTORY_MANAGE`, con `Idempotency-Key`):
  `{reason, notes, lines: [{productId, expectedStock, countedStock}]}`. Si las existencias ya no son `expectedStock`, 400 en
  `lines[i].countedStock` y no se registra nada.
- **Lotes y vencimiento**: `tracking` es `NONE`, `LOT` o `SERIAL` (solo con `trackInventory`). Si no se envía, el alta usa `NONE` y el `PUT`
  no lo cambia. Con existencias no se puede cambiar, y un artículo con lotes se crea sin `initialStock`.
  - `GET /inventory/lots?warehouseId&productId&query&expiresUntil&page&size` (`INVENTORY_READ`): los lotes con existencias, del que
    vence primero al que no vence. `lot` es `null` en lo que entró sin lote. `expiresOn` es el último día en que se puede vender,
    según la fecha de la empresa; después, `expired` es `true` y `available`, 0.
  - Una venta aparta y saca primero lo que vence antes. Lo vencido no se vende, no se aparta ni se transfiere, y un artículo con
    lotes no baja de cero aunque la empresa venda sin existencias. Una devolución vuelve a los lotes de los que salió.
  - En el ajuste, cada línea cuenta un lote: `{productId, lot, expiresOn, expectedStock, countedStock}`, con las existencias de ese
    lote. `expiresOn` cambia la fecha del lote en todos los almacenes. Sin `lot` solo se puede restar. El motivo `EXPIRED` solo
    resta y, con lotes, solo de los vencidos.
  - `lots` en el historial: qué lotes movió cada movimiento, con signo. En las existencias por almacén, `expired` es lo vencido y
    `tracking` dice si el artículo se cuenta por lote.
  - Recepción de una compra: cada línea lleva `lot` y `expiresOn` (opcional), y un artículo que llega en dos lotes va en dos líneas.
    Con lotes, `lot` es obligatorio (`lotRequired`); sin lotes no se admite (`lotNotTracked`). Una compra con artículos por lote no se
    puede registrar como ya recibida (`receptionStatus: receptionNeedsLots`): se registra pendiente y se recibe con sus lotes.
  - Factura: cada línea puede llevar `lot`, y toda su cantidad sale de él; dos lotes son dos líneas. Sin `lot` sale lo que vence
    primero. Si el lote venció, `lines[i].lot: lotExpired`; si no alcanza, `lines[i].quantity: insufficientStock`. Las cotizaciones y
    las facturas recurrentes no lo admiten. Una nota de crédito devuelve al lote de la línea.
  - Transferencia: cada línea del borrador puede llevar `lot`, con las mismas reglas que la factura (si no alcanza,
    `transferNotAvailable`); al recibir no se indica.
- **Números de serie**: `tracking: SERIAL`, con las mismas reglas que los lotes (solo con `trackInventory`, sin `initialStock` y sin
  cambiar con existencias). Un serial es un lote de una sola unidad, así que en el historial y en el ajuste va en `lot`.
  - `warrantyMonths` (1 a 120, opcional) es la garantía que se da al cliente, desde la fecha de la factura. Solo con `SERIAL`
    (`onlySerialized`). El `PUT` que no lo envía la quita.
  - `GET /inventory/serials?query&productId&warehouseId&status&page&size` (`INVENTORY_READ`): los seriales, también los que ya no
    están. `status` es `IN_STOCK`, `SOLD`, `RETURNED_TO_SUPPLIER` o `LOST` (lo sacó un ajuste). `warehouseId` es `null` si no está en
    existencia o si va de un almacén a otro. Trae la última compra y, solo mientras esté vendido, la factura, `customerId` y
    `warrantyUntil`, el último día de garantía.
  - En el ajuste, un serial está (`"1"`) o no está (`"0"`): `serialOneUnit` si se cuenta otra cantidad, `serialInStock` si aparece
    uno que ya está en otro almacén y `serialRequired` si entra una unidad sin serial. No lleva `expiresOn`.
  - En los documentos, `serials` es la lista de seriales de la línea: uno por unidad (`serialsMustMatch(quantity)`), con cantidades
    enteras, hasta 500, y se guardan en mayúsculas. Un serial no puede llevar `, ; | ( ) =` (`invalidSerial`) ni repetirse
    (`serialRepeated`). Si el artículo no lleva seriales, no se admite (`serialNotTracked`).
  - Recepción de una compra: obligatorios. `serialAlreadyInStock` si uno ya está en existencia. Una compra con artículos con serial
    no se puede registrar como ya recibida (`receptionStatus: receptionNeedsSerials`).
  - Factura: obligatorios al emitirla; un borrador puede no tenerlos. `serialNotAvailable` si uno no está en el almacén o lo apartó
    otro documento. Las cotizaciones y las facturas recurrentes no los admiten.
  - Nota de crédito: los que vuelven, de los que quedan en la línea (`serialNotInDocument`). Si se acredita todo lo que queda, se
    pueden omitir.
  - Nota del suplidor: siempre obligatorios, de los que trajo la compra (`returnable[].serials`), y deben estar en el almacén del
    que salen (`serialNotAvailable`).
  - Transferencia: el borrador puede no tenerlos, pero hacen falta para enviarla; al recibir una parte se dice cuáles llegaron.
    `receivedSerials` son los que ya llegaron.
- **Kardex**: `GET /products/{id}/kardex?from&to&warehouseId&kind&page&size`, por fecha del documento. Los saldos se suman
  al leer: `kind` oculta filas, pero no cambia los saldos. Con un almacén elegido el saldo no lleva valor, porque el costo
  promedio es de toda la empresa. Sin `PRODUCTS_COST_READ` los costos y valores no llegan, tampoco en el CSV. El CSV usa los
  mismos filtros, `language` y un máximo de 5000 filas.
- **Revalorización**: `POST /inventory/revaluations` (con `Idempotency-Key`): `{productId, unitCost, reason}`. Cambia lo que
  vale cada unidad en todos los almacenes, sin mover existencias. 400 en `unitCost` si no hay existencias o no cambia nada.
  Editar el costo en la ficha no revaloriza lo que ya hay.
- **Transferencias entre almacenes**: `/inventory/transfers` (leer, `INVENTORY_READ`; el resto, `INVENTORY_MANAGE`).
  `GET ?status&page&size` trae la lista sin `lines`; `GET /{id}`, el detalle. `POST` y `PUT /{id}` guardan un borrador
  `{fromWarehouseId, toWarehouseId, notes, lines: [{productId, quantity}]}`, que no mueve existencias.
  - Acciones: `POST /{id}/send`, `/receive` (`lines`: lo que llegó ahora), `/close` (`reason`) y `/cancel` (solo un borrador).
    Todas llevan `version` e `Idempotency-Key`; repetir una con la misma clave devuelve la transferencia como está ahora.
    409 si `version` no es la actual.
  - Estados: `DRAFT` → `IN_TRANSIT` → `RECEIVED`, o `CANCELLED`. Una recepción parcial la deja en `IN_TRANSIT`.
  - Lo que está en camino no pertenece a ningún almacén ni se puede vender, pero sigue en `currentStock` y en `stockValue` del
    artículo; `inTransit` dice cuánto es. Al cerrar, lo que falta sale con un ajuste `LOSS` en el origen (`adjustmentNumber`).
  - 400 en `lines[i].quantity` si no hay disponible en el origen (`send`) o si llega más de lo que falta (`receive`).
- `type` no cambia tras el alta. `trackInventory` no puede desactivarse si hay existencias. Ambos responden 400.
- **SKU**: único por empresa sin distinguir mayúsculas. Si falta, también en el `PUT`, lo genera el servidor
  (`PRO-007`, `SER-008`).
- El `PUT` reemplaza **todos** los campos editables. `version` debe ser la del último detalle leído.
- Se rechaza lo que no aplica: `barcode` en un servicio, o `initialStock`, `warehouseId`, `minStock`, `maxStock` y `location` sin
  control de inventario.
- `mainSupplierId` es un proveedor de la misma empresa. Puede estar inactivo: se conserva al editar. Uno que no
  existe es 400 en `mainSupplierId`. `mainSupplierName` es `null` si el rol no tiene `SUPPLIERS_READ` o si
  purchasing-service no responde.

## Errores

| Estado | Cuándo |
|---|---|
| 400 | Validación: `campo: mensaje; ...` |
| 401 / 403 | Sin JWT / sin permiso |
| 404 | El artículo no existe en esa empresa |
| 409 | SKU duplicado o `version` desactualizada, con el mismo mensaje |
| 503 / 504 | Un servicio no está disponible o no responde a tiempo. El frontend no reintenta las escrituras |

En el alta, un 409 solo puede ser por el SKU. En la edición, la pantalla vuelve a pedir el detalle y compara `version`.

El alta **no es idempotente** y, si no se envía `sku`, repetirla tras un 504 **duplica** el artículo en vez de dar 409:
por eso el aviso pide comprobar el listado antes.

## Mock (MSW)

`src/mocks/products.ts` guarda los artículos en memoria por empresa; el listado, el resumen y los valores calculados
salen del mismo almacén. Arranca con los 6 artículos de la maqueta y 25 más, siempre los mismos. Diferencias con un
servidor real: `mainSupplierName` es siempre `null` (no conoce los proveedores; la ficha lo pide a la API real), no
comprueba que `mainSupplierId` exista y admite 4 decimales en las cantidades (no lee la configuración).
