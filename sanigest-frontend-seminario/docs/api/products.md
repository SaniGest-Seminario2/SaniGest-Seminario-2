# Products, services and inventory

Implemented in catalog-service and the gateway, behind `VITE_FEATURE_PRODUCTS` (on by default). `src/mocks/products.ts` simulates it in the
tests and, with `VITE_MOCK_PRODUCTS=true` and `npm run dev`, in the browser. If the backend changes something, update this file and
`src/types/products.ts` in the same PR.

It follows the same conventions as [suppliers](suppliers.md): route under `/companies/{companyId}`, `ApiResponse` response, errors with a
code per field, authorization in company-service and a `409` that does not say why.

- [Endpoints](#endpoints) · [Types](#types) · [Variants](#variants) · [Price lists](#price-lists) · [Categories and brands](#categories-and-brands) · [List and summary](#list-and-summary) · [Rules](#rules) · [Inventory](#inventory) ·
  [Lots](#lots-and-expiry) · [Serial numbers](#serial-numbers) · [Transfers](#transfers-between-warehouses) · [Errors](#errors) ·
  [Mock](#mock-msw)

## Endpoints

All of them under `/companies/{companyId}`.

| Method | Route | Success | Permission |
|---|---|---|---|
| `GET` | `/products` | 200 → `Page<ProductListItem>` | `PRODUCTS_READ` |
| `GET` | `/products/summary` | 200 → `ProductSummary` | `PRODUCTS_READ` |
| `POST` | `/products` | 201 → `ProductDetail` | `PRODUCTS_CREATE` |
| `POST` | `/products/import` | 200 → `{newCount, existingRows}` | `PRODUCTS_CREATE` |
| `GET` | `/products/{id}` | 200 → `ProductDetail` | `PRODUCTS_READ` |
| `PUT` | `/products/{id}` | 200 → `ProductDetail` | `PRODUCTS_UPDATE` |
| `POST` | `/products/{id}/variants` | 201 → `ProductDetail` of the parent | `PRODUCTS_CREATE` and `PRODUCTS_UPDATE` |
| `GET` | `/products/{id}/stock-movements` | 200 → page of movements | `INVENTORY_READ` |
| `GET` | `/products/{id}/kardex` | 200 → page of movements with balances | `INVENTORY_READ` |
| `GET` | `/products/{id}/kardex/export` | 200 → CSV | `INVENTORY_READ` and `REPORTS_EXPORT` |
| `POST` | `/products/stock-adjustments` | 201 → adjustment | `INVENTORY_MANAGE` |
| `GET` | `/inventory/lots` | 200 → page of lots | `INVENTORY_READ` |
| `GET` | `/inventory/serials` | 200 → page of serial numbers | `INVENTORY_READ` |
| `POST` | `/inventory/revaluations` | 201 → `StockRevaluation` | `INVENTORY_MANAGE` and `PRODUCTS_COST_READ` |
| several | `/inventory/transfers` | see [Transfers](#transfers-between-warehouses) | `INVENTORY_READ` to read, `INVENTORY_MANAGE` for the rest |

Every role has `PRODUCTS_READ`. OWNER, ADMIN and PURCHASING_MANAGER have `PRODUCTS_CREATE` and `PRODUCTS_UPDATE`.

An import saves all the rows or none. `existingRows` are the positions, from 0, of the rows skipped because the product already existed.

## Types

```ts
type ProductType = 'PRODUCT' | 'SERVICE';
type StockStatus = 'AVAILABLE' | 'AT_MINIMUM' | 'LOW' | 'OUT_OF_STOCK';

type ProductInput = {
  type: ProductType;
  name: string;                    // required, ≤ 200
  sku?: string;                    // ≤ 50, unique per company; if missing, the server generates it
  categoryId?: string;             // required; active and for this type of item
  brandId?: string;                // active
  barcode?: string;                // ≤ 50, only PRODUCT
  unit: ProductUnit;               // must match the type
  units?: UnitConversionInput[];   // only PRODUCT; see Units of a product
  description?: string;            // ≤ 1000
  cost: string;                    // without ITBIS, ≥ 0, 2 decimals
  price: string;                   // without ITBIS, ≥ 0, 2 decimals
  taxRate: '18.00' | '16.00' | '0.00';
  taxExempt?: boolean;             // exempt: only with 0.00; without it, 0.00 is taxed at 0 %
  trackInventory: boolean;         // always false in SERVICE
  tracking?: 'NONE' | 'LOT' | 'SERIAL';   // only with trackInventory
  warrantyMonths?: number;         // 1–120, only with SERIAL
  minStock?: string;               // minStock, maxStock and location: only with trackInventory
  maxStock?: string;               // ≥ minStock
  location?: string;               // ≤ 150
  mainSupplierId?: string;
  status: 'ACTIVE' | 'INACTIVE';
  availableForSale: boolean;
  availableForPurchase: boolean;
};

type CreateProductRequest = ProductInput & { initialStock?: string; warehouseId?: string };  // "0" and the default warehouse if missing
type UpdateProductRequest = ProductInput & { version: number };

type ProductDetail = ProductInput & {
  id: string; companyId: number; sku: string; version: number;
  finalPrice: string; grossProfit: string | null; grossMargin: string | null;   // calculated by the server
  currentStock: string | null; inTransit: string | null; stockStatus: StockStatus | null; stockValue: string | null;
  mainSupplierName: string | null;
  parentId: string | null; attributes: ProductAttribute[]; hasVariants: boolean;   // see Variants
  createdBy: string; createdAt: string; updatedAt: string;
};

type ProductListItem = Pick<ProductDetail, 'id' | 'sku' | 'name' | 'type' | 'categoryId' | 'brandId' | 'cost' | 'price'
  | 'minStock' | 'currentStock' | 'stockStatus' | 'status' | 'parentId' | 'attributes'> & { variantCount: number };

type ProductSummary = { total: number; products: number; services: number; lowOrOutOfStock: number };
```

In the responses, an optional field without a value is `null`. So are `cost`, `grossProfit`, `grossMargin` and `stockValue` without
`PRODUCTS_COST_READ`.

### Units (fixed lists)

| Type | Units |
|---|---|
| `PRODUCT` | `UNIT`, `BOX`, `PACKAGE`, `POUND`, `KILOGRAM`, `LITER`, `METER` |
| `SERVICE` | `SERVICE`, `HOUR`, `DAY`, `MONTH`, `PROJECT` |

### Units of a product

A product can also be bought or sold in other units, besides its own `unit`: a box of 12.

```ts
type UnitConversion = {
  unit: ProductUnit;               // different from the product's own and from the others
  factor: string;                  // how many of the product's own unit it holds: > 0, up to 6 decimals
  barcode: string | null;
  forSale: boolean; forPurchase: boolean;
};
type UnitConversionInput = Omit<UnitConversion, 'barcode'> & { barcode?: string };
```

- **Stock, cost and prices are always those of the product's own unit**, and so are the price lists, the Kardex, the receipts of goods, the
  returns to suppliers, the adjustments and the transfers.
- The lines of invoices, quotes, recurring invoices and purchases accept `unit`. Their quantity and price are those of that unit, and the
  document stores its `unitFactor`: changing it later in the product does not change the document. Without `unit` it is the product's own.
- Without a price set by hand, the price is the one of the own unit × `factor`, with 2 decimals.
- A unit that is not for sale, or for purchase, is a 400 in `lines[i].unit` (`unitNotSold`, `unitNotPurchased`).
- **Barcodes:** one belongs to a single product of the company, whatever its unit (`barcodeTaken`). `code` and `q` also look for those of
  the units: whoever scans compares them with `units` to know which one it is.
- New variants get the units of their parent, without barcodes.
- The import does not accept them.

## Variants

An item with variants (the parent) only groups them: it has no stock and is neither sold nor bought. Each variant is an item like any
other, with its own SKU, barcode, price, cost and stock, and is read and edited with the same endpoints.

```ts
type ProductAttribute = { name: string; values: string[] };   // in the parent, all the values; in a variant, its own one
type CreateVariantsRequest = {
  version: number;                 // of the parent
  attributes: ProductAttribute[];  // 1–3, always with all their values
  variants: { values: string[]; sku?: string; barcode?: string; cost?: string; price?: string; initialStock?: string }[];   // 1–100
  trackInventory: boolean; tracking?: 'NONE' | 'LOT' | 'SERIAL'; minStock?: string;   // the same for all of them
};
```

- All the chosen combinations are created or none, and a parent has at most 100. `values` has one value per attribute, in their order.
- Without `sku` it is that of the parent with a number (`CAM-01`). Without `cost` or `price` they are the parent's. Category, brand, unit,
  tax, description and supplier are copied from it, and afterwards each item changes on its own.
- An item becomes a parent only if it has no stock movements, transfers or documents. Otherwise it answers 400 in `productId`.
- With variants already created, the attributes keep their names and order; values can be added.
- Renaming the parent renames the variants that kept their generated name (`Camiseta - M / Rojo`). Deactivating it deactivates them;
  activating it again does not bring them back.
- An invoice, quote, recurring invoice or purchase with a parent in a line answers 400.

## Price lists

Prices other than the catalog's, for the customers of a category or for some of them.

| Method | Path | Response | Permission |
|---|---|---|---|
| `GET` | `/price-lists` | 200 → `PriceListSummary[]`. With `?customerId=`, only the one assigned to that customer | `PRODUCTS_READ` |
| `GET` | `/price-lists/{id}` | 200 → `PriceList` | `PRODUCTS_READ` |
| `POST` / `PUT` | `/price-lists`, `/price-lists/{id}` | 201 / 200 → `PriceList`. The `PUT` sends its `version` and all its prices | `PRODUCTS_UPDATE` |
| `POST` | `/price-lists/{id}/import` | 200 → `{newCount, existingRows}` of `{ rows, validateOnly }`, up to 100 rows, all or none | `PRODUCTS_UPDATE` |
| `PUT` | `/customers/{id}/price-list` | 200. `{ priceListId }`, or `null` to leave them without one of their own | `PRODUCTS_UPDATE` |
| `POST` | `/invoices/prices` | 200 → `CustomerPrice[]` of `{ customerId, date, lines: [{ productId, quantity }] }`. An item that does not come has its own price | `INVOICES_CREATE` |

```ts
type PriceListInput = {
  name: string; active: boolean; validFrom?: string; validTo?: string;     // both days included
  customerCategories: CustomerCategory[];                                  // each one has one list at most
  items: { productId?: string; categoryId?: string; fixedPrice?: string; percent?: string; minQuantity?: string }[];
};
type ImportedPrice = { sku?: string; categoryId?: string; fixedPrice?: string; percent?: string; minQuantity?: string };   // a row of the import
type CustomerPrice = { productId: string; unitPrice: string; priceListId: string; priceListName: string };
```

- Each price is for an item or for a category, and is a fixed price or a percentage of the item's own (`-10` is 10 % less).
- Which one applies: the customer's list, the list of their category, the item's own price. Two lists never add up. Inside a list, the
  item goes first, then the parent it is a variant of, its category and its main category; among those, the largest `minQuantity` reached.
- The quantity is the one of the item in the whole document, and the validity is compared with the date of the document.
- The server decides the price when saving an invoice, a quote or a recurring invoice. The line keeps it with `priceListId` and
  `priceListName`: changing a list does not touch what was already saved. An invoice that comes from a quote keeps its prices.
- A line with `manualPrice: true` keeps the `unitPrice` it sends, and answers with the price it replaces in `originalPrice`. It requires
  `PRICES_OVERRIDE` (OWNER, ADMIN and BILLER), except for a price the saved document already had. The audit log keeps both prices.
- An imported price replaces the one the list had for the same item or category from the same `minQuantity`. `existingRows` are the
  identical ones, which are skipped.

## Categories and brands

| Method | Path | Response | Permission |
|---|---|---|---|
| `GET` | `/product-categories`, `/product-brands` | 200 → all of them, the inactive ones included | `PRODUCTS_READ` |
| `POST` | `/product-categories`, `/product-brands` | 201 → the new one, active | `PRODUCTS_UPDATE` |
| `PUT` | `/product-categories/{id}`, `/product-brands/{id}` | 200 → the updated one; 409 if `version` is not the current one | `PRODUCTS_UPDATE` |

```ts
type ProductCategory = {
  id: string; companyId: number; version: number; active: boolean;
  systemCode: 'OFFICE_SUPPLIES' | 'TECHNOLOGY' | 'MERCHANDISE' | 'FOOD_AND_BEVERAGES' | 'CONSULTING' | 'MAINTENANCE'
    | 'PROFESSIONAL_SERVICES' | 'OTHER' | null;   // null in the company's own
  name: string | null;             // null: that of systemCode, in the user's language
  parentId: string | null;         // null in a main category
  kind: 'PRODUCT' | 'SERVICE' | 'BOTH';
};
type ProductBrand = { id: string; companyId: number; version: number; active: boolean; name: string };
```

- Every company starts with the eight of the system, and can rename or deactivate them. Two companies can have different trees.
- There are two levels: a subcategory has no subcategories of its own, and fits in its category's `kind`.
- A name is unique in its parent, without accents or case, and for the system's also in the other language. Maximum 100 characters.
- None is deleted. Deactivating a category also deactivates its subcategories; activating it again does not bring them back.
- An item that already has an inactive category or brand keeps it. No other item can take it.

## List and summary

| Parameter | Values | Default |
|---|---|---|
| `page` | 0–10000, starting at 0 | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 characters. Name, SKU, category, main category or brand, ignoring uppercase and accents | none |
| `type` | `PRODUCT`, `SERVICE` | all |
| `stockStatus` | `AVAILABLE`, `AT_MINIMUM`, `LOW`, `OUT_OF_STOCK`. Leaves out what has no stock control | all |
| `status` | `ACTIVE`, `INACTIVE` | all |
| `withoutCost` | `true`: only those with stock valued at 0.00. Requires `PRODUCTS_COST_READ` | `false` |
| `variants` | `SELLABLE`: without the parents. `GROUPED`: one row per parent, with its `variantCount`; a variant only comes if it matches `q` and its parent does not, or with `stockStatus`, `withoutCost` or an exact code | all the items, one by one |
| `parentId` | Only the variants of that item | none |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

The summary counts the whole company, without filters and without the parents of variants. `lowOrOutOfStock` includes those exactly **at the minimum**.

## Rules

- **Money and quantities travel as text.** Money, with 2 decimals. Quantities, without extra zeros (`"120"`, `"2.5"`) and with up to 4
  decimals. The company's limit (`general.quantityDecimals`) is applied by the form, not by the server. The form uses 2 if it cannot read
  it: only OWNER, ADMIN and ACCOUNTANT have `COMPANY_SETTINGS_READ`.
- **Calculations**, rounded HALF_UP to 2 decimals:
  - `finalPrice` = price × (1 + ITBIS)
  - `grossProfit` = price − cost. It can be negative: selling below cost is allowed.
  - `grossMargin` = profit / price × 100, or `null` if the price is 0
  - `stockValue` = value of the stock at its average cost
- **Stock status:** 0 → `OUT_OF_STOCK`; below the minimum → `LOW`; equal → `AT_MINIMUM`; above → `AVAILABLE`. Without a minimum it is compared
  with 0. Without stock control, `currentStock`, `stockStatus` and `stockValue` are `null`.
- `type` does not change after creating. `trackInventory` cannot be turned off while there is stock. Both answer 400.
- **SKU:** unique per company, ignoring uppercase. If it is missing, also in the `PUT`, the server generates it (`PRO-007`, `SER-008`).
- The `PUT` replaces **every** editable field. `version` must be that of the last record read.
- What does not apply is rejected: `barcode` in a service, or `initialStock`, `warehouseId`, `minStock`, `maxStock` and `location` without
  stock control.
- `mainSupplierId` is a supplier of the same company. It can be inactive: it is kept when editing. One that does not exist is a 400 in
  `mainSupplierId`. `mainSupplierName` is `null` if the role does not have `SUPPLIERS_READ` or purchasing-service does not answer.

## Inventory

- **Stock:** `initialStock`, and `warehouseId` for where it enters, are only accepted in the `POST`. After that, stock only changes with
  inventory movements. Turning on stock control in an existing product starts from 0.
- **History:** `GET /products/{id}/stock-movements?page&size`, from newest to oldest:
  `{id, kind, quantity, stockAfter, documentId, documentNumber, occurredAt, reason, notes, lots}`.
  - `quantity` has a sign.
  - `kind` is `INITIAL`, `OPENING`, `PURCHASE`, `SALE`, `CUSTOMER_RETURN`, `SUPPLIER_RETURN`, `ADJUSTMENT`, `REVALUATION`, `TRANSFER_OUT` or
    `TRANSFER_IN`.
  - `reason` and `notes` only come in an adjustment.
- **Adjustment and stock count:** `POST /products/stock-adjustments`, with `Idempotency-Key`:
  `{reason, notes, lines: [{productId, expectedStock, countedStock}]}`. If the stock is no longer `expectedStock`, 400 in
  `lines[i].countedStock` and nothing is recorded.
- **Kardex:** `GET /products/{id}/kardex?from&to&warehouseId&kind&page&size`, by document date. Balances are added up when reading: `kind`
  hides rows but does not change the balances. With a warehouse chosen, the balance has no value, because the average cost belongs to the
  whole company. Without `PRODUCTS_COST_READ`, costs and values do not come, in the CSV either. The CSV uses the same filters, `language`, and
  at most 5,000 rows.
- **Revaluation:** `POST /inventory/revaluations`, with `Idempotency-Key`: `{productId, unitCost, reason}`. It changes what each unit is
  worth in every warehouse, without moving stock. 400 in `unitCost` if there is no stock or nothing changes. Editing the cost in the record
  does not revalue what is already there.

## Lots and expiry

`tracking: LOT`. If `tracking` is not sent, creating uses `NONE` and the `PUT` leaves it as it is. It cannot change while there is stock, and a
product with lots is created without `initialStock`.

- **Lots in stock:** `GET /inventory/lots?warehouseId&productId&query&expiresUntil&page&size`, from the first to expire to those that do not.
  `lot` is `null` for what came in without one. `expiresOn` is the last day it can be sold, by the company's date; after it, `expired` is
  `true` and `available` is 0.
- **Selling:** a sale reserves and takes first what expires first. What has expired is not sold, reserved or transferred. A product with lots
  never goes below zero, even if the company sells without stock. A return goes back to the lots it came from.
- **Adjustment:** each line counts one lot: `{productId, lot, expiresOn, expectedStock, countedStock}`, with the stock of that lot.
  `expiresOn` changes the lot's date in every warehouse. Without `lot` it can only subtract. The reason `EXPIRED` only subtracts and, with
  lots, only from expired ones.
- **History:** `lots` says which lots each movement moved, with a sign. In the stock by warehouse, `expired` is what has expired and `tracking`
  says whether the product is counted by lot.
- **Receiving a purchase:** each line has `lot` and, optionally, `expiresOn`. A product that arrives in two lots goes in two lines. With lots,
  `lot` is required (`lotRequired`); without them it is not allowed (`lotNotTracked`). A purchase with such products cannot be recorded as
  already received (`receptionStatus: receptionNeedsLots`): it is recorded as pending and received with its lots.
- **Invoice:** each line can have a `lot`, and its whole quantity comes from it; two lots are two lines. Without `lot`, what expires first goes
  out. An expired lot gives `lines[i].lot: lotExpired`; if there is not enough, `lines[i].quantity: insufficientStock`. Quotes and recurring
  invoices do not allow it. A credit note returns to the lot of the line.
- **Transfer:** each line of the draft can have a `lot`, with the same rules as the invoice (`transferNotAvailable` if there is not enough). It
  is not given when receiving.

## Serial numbers

`tracking: SERIAL`, with the same rules as lots: only with `trackInventory`, without `initialStock`, and no change while there is stock. A
serial number is a lot of a single unit, so in the history and in the adjustment it goes in `lot`.

- **Warranty:** `warrantyMonths` (1 to 120, optional) is the one given to the customer, from the invoice date. Only with `SERIAL`
  (`onlySerialized`). A `PUT` that does not send it removes it.
- **Search:** `GET /inventory/serials?query&productId&warehouseId&status&page&size` also brings those that are no longer there.
  - `status` is `IN_STOCK`, `SOLD`, `RETURNED_TO_SUPPLIER` or `LOST` (an adjustment took it out).
  - `warehouseId` is `null` if it is not in stock or is on its way between warehouses.
  - It brings the last purchase and, only while it is sold, the invoice, `customerId` and `warrantyUntil`, the last day of the warranty.
- **Adjustment:** a serial number is there (`"1"`) or not (`"0"`). `serialOneUnit` if another quantity is counted, `serialInStock` if it is
  already in another warehouse and `serialRequired` if a unit comes in without one. It has no `expiresOn`.
- **In documents**, `serials` is the line's list: one per unit (`serialsMustMatch(quantity)`), with whole quantities, up to 500, stored in
  uppercase. It cannot contain `, ; | ( ) =` (`invalidSerial`) or repeat (`serialRepeated`). It is not allowed if the product has no serial
  numbers (`serialNotTracked`).

| Document | Serial numbers |
|---|---|
| Receiving a purchase | Required. `serialAlreadyInStock` if one is already there. Such a purchase cannot be recorded as already received (`receptionStatus: receptionNeedsSerials`) |
| Invoice | Required when issuing; a draft may lack them. `serialNotAvailable` if one is not in the warehouse or another document reserved it. Quotes and recurring invoices do not allow them |
| Credit note | Those that come back, from the ones left in the line (`serialNotInDocument`). They can be left out if everything left is credited |
| Supplier's note | Always required, from those the purchase brought (`returnable[].serials`), and in the warehouse they leave from (`serialNotAvailable`) |
| Transfer | The draft may lack them, but sending needs them. When receiving a part, say which ones arrived. `receivedSerials` are those already received |

## Transfers between warehouses

`GET /inventory/transfers?status&page&size` brings the list without `lines`; `GET /inventory/transfers/{id}`, the detail. `POST` and
`PUT /{id}` save a draft, which does not move stock: `{fromWarehouseId, toWarehouseId, notes, lines: [{productId, quantity}]}`.

- **Actions:** `POST /{id}/send`, `/receive` (`lines`: what arrived now), `/close` (`reason`) and `/cancel` (only a draft). All of them carry
  `version` and `Idempotency-Key`; repeating one with the same key returns the transfer as it is now. 409 if `version` is not the current one.
- **Statuses:** `DRAFT` → `IN_TRANSIT` → `RECEIVED`, or `CANCELLED`. Receiving only a part leaves it in `IN_TRANSIT`.
- What is on its way belongs to no warehouse and cannot be sold, but it still counts in the product's `currentStock` and `stockValue`;
  `inTransit` says how much it is. When closing, what is missing leaves with a `LOSS` adjustment at the source (`adjustmentNumber`).
- 400 in `lines[i].quantity` if the source does not have enough (`send`) or more arrives than is missing (`receive`).

## Errors

| Status | When |
|---|---|
| 400 | Validation, with a code per field |
| 401 / 403 | No JWT / no permission |
| 404 | The product does not exist in that company |
| 409 | Duplicated SKU or `version` out of date, with the same message |
| 503 / 504 | A service is not available or ran out of time. The frontend does not retry writing |

When creating, a 409 can only be because of the SKU. When editing, the screen asks for the record again and compares `version`.

Creating is **not idempotent**. Without a `sku`, repeating it after a 504 **duplicates** the product instead of giving 409: that is why the
notice asks to check the list first.

## Mock (MSW)

`src/mocks/products.ts` keeps the products in memory by company, and the list, the summary and the calculated values come from there. It
always starts with the same 6 products and 25 more. Differences from the real server:

- `mainSupplierName` is always `null`: it does not know the suppliers, and the record asks the real API for it.
- It does not check that `mainSupplierId` exists.
- It allows 4 decimals in quantities: it does not read the settings.
