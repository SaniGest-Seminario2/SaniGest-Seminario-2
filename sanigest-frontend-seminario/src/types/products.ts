/** catalog-service's contract, in docs/api/products.md: if something changes, update both in the same PR. */
import type { Schemas } from './api'
import { translator } from '@/shared/i18n'
import { TAX_RATES, type TaxRate } from './documents'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

export type ProductType = ProductDetail['type']
export type StockStatus = NonNullable<ProductDetail['stockStatus']>
export type ProductStatus = ProductDetail['status']
/** "Exento" option of the ITBIS dropdowns: it travels as rate `0.00` plus the exempt mark. */
export const EXEMPT = 'EXEMPT'
export type TaxOption = TaxRate | typeof EXEMPT

export type ProductCategory = Schemas['ProductCategoryBody']
export type ProductBrand = Schemas['ProductBrandBody']
/** What a category classifies. */
export type CategoryKind = ProductCategory['kind']
/** The ones every company starts with. */
export type SystemCategoryCode = NonNullable<ProductCategory['systemCode']>
/** `name` empty only in one of the system: it goes back to its name. `parentId` empty: a main category. */
export type ProductCategoryInput = { name: string; parentId: string; kind: CategoryKind }
export type ProductBrandInput = { name: string }

export const UNITS_BY_TYPE = {
  PRODUCT: ['UNIT', 'BOX', 'PACKAGE', 'POUND', 'KILOGRAM', 'LITER', 'METER'],
  SERVICE: ['SERVICE', 'HOUR', 'DAY', 'MONTH', 'PROJECT'],
} as const
export type ProductUnit = (typeof UNITS_BY_TYPE)[ProductType][number]

/** Another unit in which a product is bought or sold, besides its own, in which its stock is counted. `factor`: how many of them it holds. */
export type UnitConversion = Schemas['ProductUnitBody']
export type UnitConversionInput = Omit<UnitConversion, 'barcode'> & { barcode?: string }

export type ProductInput = {
  type: ProductType
  name: string
  /** If it is missing, the server generates it. */
  sku?: string
  categoryId?: string
  brandId?: string
  /** Only `PRODUCT`. */
  barcode?: string
  unit: ProductUnit
  /** Only `PRODUCT`, and only if it has any. */
  units?: UnitConversionInput[]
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

export type ProductSummary = Schemas['ProductSummaryBody']

/** What tells the variants of an item apart: on the parent, with all its values; on a variant, with its own one. */
export type ProductAttribute = Schemas['ProductAttributeBody']

/** A combination to create. What is missing comes from the parent; the SKU is generated. */
export type NewProductVariant = {
  /** One per attribute, in the same order. */
  values: string[]
  sku?: string
  barcode?: string
  cost?: string
  price?: string
  initialStock?: string
}
/** The first time, the item becomes their parent. `trackInventory`, `tracking` and `minStock` are the same for all of them. */
export type CreateVariantsRequest = Pick<ProductInput, 'trackInventory' | 'tracking' | 'minStock'> & {
  version: number
  attributes: ProductAttribute[]
  variants: NewProductVariant[]
}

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
  /** Only the variants of this item. */
  parentId?: string
  /** `SELLABLE`: without the parents, for choosing what is sold or bought; `GROUPED`: each parent stands for its variants. */
  variants?: 'SELLABLE' | 'GROUPED'
  sort?: 'name,asc' | 'createdAt,desc'
}

export const TRACKINGS = ['NONE', 'LOT', 'SERIAL'] as const satisfies readonly ProductDetail['tracking'][]
export const PRODUCT_TYPES = ['PRODUCT', 'SERVICE'] as const satisfies readonly ProductType[]
export const STOCK_STATUSES = ['AVAILABLE', 'AT_MINIMUM', 'LOW', 'OUT_OF_STOCK'] as const satisfies readonly StockStatus[]
export const PRODUCT_STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly ProductStatus[]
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
export const taxOptionOf = (part: Pick<ProductDetail, 'taxRate' | 'taxExempt'>): TaxOption => (part.taxExempt ? EXEMPT : part.taxRate)
/** Dropdown option → the rate used in the calculation. */
export const taxRateOf = (option: TaxOption): TaxRate => (option === EXEMPT ? '0.00' : option)
export const SYSTEM_CATEGORY_LABELS: Readonly<Record<SystemCategoryCode, string>> = {
  OFFICE_SUPPLIES: t('category_OFFICE_SUPPLIES'),
  TECHNOLOGY: t('category_TECHNOLOGY'),
  MERCHANDISE: t('category_MERCHANDISE'),
  FOOD_AND_BEVERAGES: t('category_FOOD_AND_BEVERAGES'),
  CONSULTING: t('category_CONSULTING'),
  MAINTENANCE: t('category_MAINTENANCE'),
  PROFESSIONAL_SERVICES: t('category_PROFESSIONAL_SERVICES'),
  OTHER: t('category_OTHER'),
}
export const CATEGORY_KINDS = ['PRODUCT', 'SERVICE', 'BOTH'] as const satisfies readonly CategoryKind[]
export const CATEGORY_KIND_LABELS: Readonly<Record<CategoryKind, string>> = {
  PRODUCT: t('kind_PRODUCT'), SERVICE: t('kind_SERVICE'), BOTH: t('kind_BOTH'),
}
export const PRODUCT_UNIT_LABELS: Readonly<Record<ProductUnit, string>> = {
  UNIT: doc('unit_UNIT'), BOX: doc('unit_BOX'), PACKAGE: doc('unit_PACKAGE'), POUND: doc('unit_POUND'), KILOGRAM: doc('unit_KILOGRAM'),
  LITER: doc('unit_LITER'), METER: doc('unit_METER'), SERVICE: doc('unit_SERVICE'), HOUR: doc('unit_HOUR'), DAY: doc('unit_DAY'),
  MONTH: doc('unit_MONTH'), PROJECT: doc('unit_PROJECT'),
}

export const unitsOf = (type: ProductType): readonly ProductUnit[] => UNITS_BY_TYPE[type]
