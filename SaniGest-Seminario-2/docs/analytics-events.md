# Eventos de ventas, compras y costos (analítica)

Billing y Purchasing publican cada venta y cada compra registrada para que Analytics Service construya sus propias
tablas de lectura sin consultar bases ajenas. Ambos eventos salen por el outbox (`libraries/outbox`), en la misma
transacción que emite o registra el documento: si la transacción se revierte, no hay evento; si Kafka no está, el evento
espera en `outbox_events` (at-least-once).

```
Billing Service     ── billing.sales.v1         (clave = companyId, 3 particiones, 30 días) ──▶ Analytics Service
Purchasing Service  ── purchasing.purchases.v1  (clave = companyId, 3 particiones, 30 días) ──▶ Analytics Service
Catalog Service     ── catalog.product-costs.v1 (clave = companyId, 3 particiones, 30 días) ──▶ Analytics Service
```

La clave es la empresa para que el consumidor reciba en orden los documentos de cada una. La retención es más larga que la
de los otros topics (7 días) porque no llevan datos personales y permite reconstruir proyecciones.

## `billing.sale.recorded` v1 — `SaleRecordedEvent`

Contrato: `libraries/billing-event-contract`. Se publica cuando una factura pasa a `ISSUED` (al crearla o desde un
borrador). Una factura emitida es inmutable, así que una venta produce un solo evento de este tipo; `eventId` se deriva de la factura
y el consumidor deduplica por él.

| Campo | Notas |
|---|---|
| `saleId`, `companyId`, `number` | id de la factura, empresa, número interno |
| `issueDate`, `dueDate` | `yyyy-MM-dd`; `dueDate` es `null` al contado |
| `paymentCondition` | `CASH` / `CREDIT` |
| `receiptType` | `CONSUMIDOR_FINAL` / `CREDITO_FISCAL` / `REGIMEN_ESPECIAL` / `GUBERNAMENTAL` |
| `customerId`, `createdBy` | solo ids: sin nombre, RNC ni correo del cliente |
| `subtotal`, `discount`, `itbis`, `total` | texto decimal con 2 decimales |
| `lines[]` | `productId`, `productName`, `itemType` (`PRODUCT`/`SERVICE`), `quantity`, `unitPrice` e importes de la línea |

`total` incluye la [propina y otros impuestos](invoice-api.md#propina-y-otros-impuestos) de la factura, que no van en ninguna línea ni son ingreso:
puede superar `subtotal − discount + itbis`. Lo mismo vale para lo acreditado.

Incluye productos **y** servicios (a diferencia de `inventory.stock-movements.v1`, que solo lleva productos).

## `billing.sale.credited` v1 — `SaleCreditedEvent`

Mismo topic que las ventas. Se publica al emitir una [nota de crédito](credit-note-api.md); `eventId` se deriva de ella.
Analytics resta sus importes de la venta, en la fecha de la venta, y borra la que queda acreditada entera. Si la nota llega
antes que la venta, la guarda y la resta después. Desplegar Analytics antes que Billing: una versión sin este evento lo
descarta.

| Campo | Notas |
|---|---|
| `creditNoteId`, `saleId`, `companyId`, `number`, `creditDate` | |
| `subtotal`, `discount`, `itbis`, `total` | lo acreditado, en positivo |
| `lines[]` | `saleLine` (posición en la venta, desde 1), `quantity` e importes |

## `purchasing.purchase.recorded` v1 — `PurchaseRecordedEvent`

Contrato: `libraries/purchasing-event-contract`. Se publica cuando un documento pasa a `REGISTERED`: compras con
cualquier estado de recepción, gastos y activos.

| Campo | Notas |
|---|---|
| `purchaseId`, `companyId`, `number`, `type` | `type`: `PURCHASE` / `EXPENSE` / `ASSET` |
| `documentDate`, `dueDate`, `paymentCondition` | igual que en ventas |
| `receptionStatus` | `PENDING` / `PARTIAL` / `COMPLETE`, o `null` |
| `supplierId`, `createdBy` | ids |
| `expenseCategory`, `assetCategory` | nombre de la categoría, solo en gastos o activos |
| `extraCost` | lo que cuesta además del neto: selectivo, otros impuestos, propina e ITBIS llevado al costo. Falta en eventos anteriores: 0 |
| totales y `lines[]` | un gasto no tiene líneas; en activos `productId` puede ser `null` (línea descriptiva) |

## `purchasing.supplier-note.recorded` v1 — `SupplierNoteRecordedEvent`

Mismo topic que las compras. Se publica al registrar una [nota de un proveedor](supplier-note-api.md); `eventId` se deriva de
ella. Analytics la guarda aparte (`purchase_notes`): el tablero la suma o resta en la fecha de la compra, y el estado de
resultados, en la de la nota. Puede llegar antes que su compra. Desplegar Analytics antes que Purchasing: una versión sin este
evento lo descarta.

| Campo | Notas |
|---|---|
| `noteId`, `purchaseId`, `companyId`, `number`, `noteDate` | |
| `kind` | `CREDIT` baja el costo; `DEBIT` lo sube |
| `purchaseType`, `expenseCategory` | los de la compra |
| `net`, `itbis`, `total` | en positivo; `net` es sin ITBIS |
| `extraCost` | sus propios selectivo, otros impuestos y propina, y su parte del ITBIS llevado al costo. Falta en eventos anteriores: 0 |

## `catalog.product.cost` v1 — `ProductCostEvent`

Contrato: `libraries/inventory-event-contract`. Catalog lo publica por el outbox al registrar un producto y cada vez que cambia el costo de
su ficha: es el costo de lo que la empresa ya tenía, que no está en ninguna compra ([report-api.md](report-api.md)). `eventId` se deriva
del producto y su versión. Los productos anteriores a este evento lo reciben al arrancar Catalog (`ProductCostBackfill`).

| Campo | Notas |
|---|---|
| `productId`, `companyId` | |
| `openingStock` | existencia con que se registró; `"0"` si no tenía |
| `unitCost` | el de la ficha, sin ITBIS; `"0"` si no se conoce |

## Variables

| Variable | Usada por | Valor por defecto |
|---|---|---|
| `BILLING_SALES_TOPIC` | billing, kafka-init | `billing.sales.v1` |
| `PURCHASING_PURCHASES_TOPIC` | purchasing, kafka-init | `purchasing.purchases.v1` |
| `CATALOG_PRODUCT_COSTS_TOPIC` | catalog, analytics, kafka-init | `catalog.product-costs.v1` |

Las facturas y compras registradas antes de este cambio no tienen evento: Analytics Service necesitará una carga inicial
(backfill) si se quiere el histórico.
