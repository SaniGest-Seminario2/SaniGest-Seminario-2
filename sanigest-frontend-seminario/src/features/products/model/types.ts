/** catalog-service's contract, in docs/api/products.md: if something changes, update both in the same PR. */
import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

export type ProductType = ProductDetail['type']
export type StockStatus = NonNullable<ProductDetail['stockStatus']>
export type ProductStatus = ProductDetail['status']
/** ITBIS in %: the rates the DGII accepts. */
export type TaxRate = ProductDetail['taxRate']
/** "Exento" option of the ITBIS dropdowns: it travels as rate `0.00` plus the exempt mark. */
export const EXEMPT = 'EXEMPT'
export type TaxOption = TaxRate | typeof EXEMPT

/** Fixed list for now: the category administration is left for later. `OTHER` works for both types. */
export const CATEGORIES_BY_TYPE = {
  PRODUCT: ['OFFICE_SUPPLIES', 'TECHNOLOGY', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'OTHER'],
  SERVICE: ['CONSULTING', 'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER'],
} as const
export type ProductCategory = (typeof CATEGORIES_BY_TYPE)[ProductType][number]

export const UNITS_BY_TYPE = {
  PRODUCT: ['UNIT', 'BOX', 'PACKAGE', 'POUND', 'KILOGRAM', 'LITER', 'METER'],
  SERVICE: ['SERVICE', 'HOUR', 'DAY', 'MONTH', 'PROJECT'],
} as const
export type ProductUnit = (typeof UNITS_BY_TYPE)[ProductType][number]

export type ProductInput = {
  type: ProductType
  name: string
  /** If it is missing, the server generates it. */
  sku?: string
  category?: ProductCategory
  /** Only `PRODUCT`. */
  barcode?: string
  unit: ProductUnit
  description?: string
  /** Money without ITBIS: string with 2 decimals. */
  cost: string
  price: string
  taxRate: TaxRate
  /** Exempt, different from taxed at 0 % (exports). Only with rate `0.00`; it is sent if it is `true`. */
  taxExempt?: boolean
  /** Always `false` in `SERVICE`. */
  trackInventory: boolean
  /** `LOT`: its stock is kept lot by lot, with their expiry dates; `SERIAL`, unit by unit. Only with `trackInventory`. */
  tracking?: ProductDetail['tracking']
  /** Given to the customer, from the date of the invoice. Only with `SERIAL`; without it, there is none. */
  warrantyMonths?: number
  /** Quantities and location: only with `trackInventory`. */
  minStock?: string
  maxStock?: string
  location?: string
  mainSupplierId?: string
  status: ProductStatus
  availableForSale: boolean
  availableForPurchase: boolean
}

/** The initial stock only exists on creation; after that it changes with inventory movements. */
export type CreateProductRequest = ProductInput & { initialStock?: string; /** Where it enters; without it, the main one. */ warehouseId?: string }
/** Replaces all the editable fields; an optional one that is not sent becomes empty (the SKU is generated again). */
export type UpdateProductRequest = ProductInput & { version: number }

export type ProductDetail = Schemas['ProductDetailBody']

/** Row of `GET /companies/{companyId}/products`. */
export type ProductListItem = Schemas['ProductListItemBody']

/** `OPENING`: stock the product already had when the history was activated. */
export type StockMovementKind = StockMovement['kind']

/** Row of `GET /products/{id}/stock-movements`, from most recent to oldest. */
export type StockMovement = Schemas['StockMovementBody']

export const STOCK_MOVEMENT_LABELS: Readonly<Record<StockMovementKind, string>> = {
  INITIAL: t('movement_INITIAL'), OPENING: t('movement_OPENING'), PURCHASE: t('movement_PURCHASE'),
  SALE: t('movement_SALE'), CUSTOMER_RETURN: t('movement_CUSTOMER_RETURN'), SUPPLIER_RETURN: t('movement_SUPPLIER_RETURN'),
  ADJUSTMENT: t('movement_ADJUSTMENT'), REVALUATION: t('movement_REVALUATION'),
  TRANSFER_OUT: t('movement_TRANSFER_OUT'), TRANSFER_IN: t('movement_TRANSFER_IN'),
}

export const STOCK_MOVEMENT_KINDS = Object.keys(STOCK_MOVEMENT_LABELS) as readonly StockMovementKind[]

export type KardexEntry = Schemas['KardexEntryBody']
/** Page of `GET /products/{id}/kardex`, from oldest to most recent. */
export type KardexPage = Schemas['KardexPageBody']
export type KardexParams = { companyId: number; id: string; from?: string; to?: string; warehouseId?: string; kind?: StockMovementKind }

export type RevalueStockRequest = { productId: string; unitCost: string; reason: string }
export type StockRevaluation = Schemas['StockRevaluationBody']
export const REVALUATION_REASON_MAX = 500

export type ProductSummary = Schemas['ProductSummaryBody']

export type ProductListParams = {
  companyId: number
  page?: number
  size?: number
  q?: string
  /** Exact barcode or SKU. It may return several: the barcode is not unique. */
  code?: string
  type?: ProductType
  stockStatus?: StockStatus
  status?: ProductStatus
  /** Only what has stock worth nothing. It requires seeing the costs. */
  withoutCost?: boolean
  sort?: 'name,asc' | 'createdAt,desc'
}

export const TRACKINGS = ['NONE', 'LOT', 'SERIAL'] as const satisfies readonly ProductDetail['tracking'][]
export const PRODUCT_TYPES = ['PRODUCT', 'SERVICE'] as const satisfies readonly ProductType[]
export const STOCK_STATUSES = ['AVAILABLE', 'AT_MINIMUM', 'LOW', 'OUT_OF_STOCK'] as const satisfies readonly StockStatus[]
export const PRODUCT_STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly ProductStatus[]
export const TAX_RATES = ['18.00', '16.00', '0.00'] as const satisfies readonly TaxRate[]
export const TAX_OPTIONS = [...TAX_RATES, EXEMPT] as const satisfies readonly TaxOption[]

export const TRACKING_LABELS: Readonly<Record<ProductDetail['tracking'], string>> = { NONE: t('tracking_NONE'), LOT: t('tracking_LOT'), SERIAL: t('tracking_SERIAL') }
export const PRODUCT_TYPE_LABELS: Readonly<Record<ProductType, string>> = { PRODUCT: t('type_PRODUCT'), SERVICE: t('type_SERVICE') }
export const STOCK_STATUS_LABELS: Readonly<Record<StockStatus, string>> = {
  AVAILABLE: t('stock_AVAILABLE'), AT_MINIMUM: t('stock_AT_MINIMUM'), LOW: t('stock_LOW'), OUT_OF_STOCK: t('stock_OUT_OF_STOCK'),
}
export const PRODUCT_STATUS_LABELS: Readonly<Record<ProductStatus, string>> = {
  ACTIVE: common('status_ACTIVE'), INACTIVE: common('status_INACTIVE'),
}
export const TAX_OPTION_LABELS: Readonly<Record<TaxOption, string>> = {
  '18.00': t('taxRate', { rate: '18%' }), '16.00': t('taxRate', { rate: '16%' }), '0.00': t('taxZero'), EXEMPT: doc('exempt'),
}
export const taxOptionOf = (p: Pick<ProductDetail, 'taxRate' | 'taxExempt'>): TaxOption => (p.taxExempt ? EXEMPT : p.taxRate)
/** Dropdown option → the rate used in the calculation. */
export const taxRateOf = (option: TaxOption): TaxRate => (option === EXEMPT ? '0.00' : option)
export const PRODUCT_CATEGORY_LABELS: Readonly<Record<ProductCategory, string>> = {
  OFFICE_SUPPLIES: t('category_OFFICE_SUPPLIES'),
  TECHNOLOGY: t('category_TECHNOLOGY'),
  MERCHANDISE: t('category_MERCHANDISE'),
  FOOD_AND_BEVERAGES: t('category_FOOD_AND_BEVERAGES'),
  CONSULTING: t('category_CONSULTING'),
  MAINTENANCE: t('category_MAINTENANCE'),
  PROFESSIONAL_SERVICES: t('category_PROFESSIONAL_SERVICES'),
  OTHER: t('category_OTHER'),
}
export const PRODUCT_UNIT_LABELS: Readonly<Record<ProductUnit, string>> = {
  UNIT: doc('unit_UNIT'), BOX: doc('unit_BOX'), PACKAGE: doc('unit_PACKAGE'), POUND: doc('unit_POUND'), KILOGRAM: doc('unit_KILOGRAM'),
  LITER: doc('unit_LITER'), METER: doc('unit_METER'), SERVICE: doc('unit_SERVICE'), HOUR: doc('unit_HOUR'), DAY: doc('unit_DAY'),
  MONTH: doc('unit_MONTH'), PROJECT: doc('unit_PROJECT'),
}

export const categoriesOf = (type: ProductType): readonly ProductCategory[] => CATEGORIES_BY_TYPE[type]
export const unitsOf = (type: ProductType): readonly ProductUnit[] => UNITS_BY_TYPE[type]
