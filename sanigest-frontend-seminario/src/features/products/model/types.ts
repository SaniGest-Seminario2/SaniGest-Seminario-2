/** Contrato de catalog-service, en docs/api/products.md: si cambia algo, actualizar ambos en el mismo PR. */
import { translator } from '@/shared/i18n'
import type { AdjustmentReason } from './adjustments'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

export type ProductType = 'PRODUCT' | 'SERVICE'
export type StockStatus = 'AVAILABLE' | 'AT_MINIMUM' | 'LOW' | 'OUT_OF_STOCK'
export type ProductStatus = 'ACTIVE' | 'INACTIVE'
/** ITBIS en %: las tasas que admite la DGII. */
export type TaxRate = '18.00' | '16.00' | '0.00'
/** Opción "Exento" de los desplegables de ITBIS: viaja como tasa `0.00` más la marca de exento. */
export const EXEMPT = 'EXEMPT'
export type TaxOption = TaxRate | typeof EXEMPT

/** Lista fija por ahora: la administración de categorías queda para después. `OTHER` vale para ambos tipos. */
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
  /** Si falta, lo genera el servidor. */
  sku?: string
  category?: ProductCategory
  /** Solo `PRODUCT`. */
  barcode?: string
  unit: ProductUnit
  description?: string
  /** Dinero sin ITBIS: string con 2 decimales. */
  cost: string
  price: string
  taxRate: TaxRate
  /** Exento, distinto de gravado al 0 % (exportaciones). Solo con tasa `0.00`; se envía si es `true`. */
  taxExempt?: boolean
  /** Siempre `false` en `SERVICE`. */
  trackInventory: boolean
  /** Cantidades y ubicación: solo con `trackInventory`. */
  minStock?: string
  maxStock?: string
  location?: string
  mainSupplierId?: string
  status: ProductStatus
  availableForSale: boolean
  availableForPurchase: boolean
}

/** La existencia inicial solo existe en el alta; después cambia con movimientos de inventario. */
export type CreateProductRequest = ProductInput & { initialStock?: string }
/** Reemplaza todos los campos editables; un opcional que no se envía queda vacío (el SKU se genera de nuevo). */
export type UpdateProductRequest = ProductInput & { version: number }

/** En las respuestas, los opcionales sin valor son `null`. */
type Resolved<T> = { [K in keyof T]-?: undefined extends T[K] ? Exclude<T[K], undefined> | null : T[K] }

export type ProductDetail = Omit<Resolved<ProductInput>, 'sku' | 'cost' | 'taxExempt'> & {
  taxExempt: boolean
  /** `null` sin `PRODUCTS_COST_READ`, igual que `grossProfit`, `grossMargin` y `stockValue`. */
  cost: string | null
  id: string
  companyId: number
  sku: string
  /** Bloqueo optimista: se devuelve tal cual en el `PUT`. */
  version: number
  /** Calculados en el servidor. `grossProfit` puede ser negativo; `grossMargin` (en %) es `null` con precio 0. */
  finalPrice: string
  grossProfit: string | null
  grossMargin: string | null
  /** `null` si no controla existencias. */
  currentStock: string | null
  stockStatus: StockStatus | null
  stockValue: string | null
  mainSupplierName: string | null
  createdBy: string
  createdAt: string | null
  updatedAt: string | null
}

/** Fila de `GET /companies/{companyId}/products`. */
export type ProductListItem = Pick<ProductDetail,
  'id' | 'sku' | 'name' | 'type' | 'category' | 'cost' | 'price' | 'minStock' | 'currentStock' | 'stockStatus' | 'status'>

/** `OPENING`: existencias que ya tenía el producto cuando se activó el historial. */
export type StockMovementKind = 'INITIAL' | 'OPENING' | 'PURCHASE' | 'SALES_INVOICE' | 'ADJUSTMENT'

/** Fila de `GET /products/{id}/stock-movements`, del más reciente al más antiguo. */
export type StockMovement = {
  id: string
  kind: StockMovementKind
  /** Con signo: positiva si entra, negativa si sale. */
  quantity: string
  stockAfter: string
  /** Compra, factura o ajuste que lo originó; `null` en `INITIAL` y `OPENING`. */
  documentId: string | null
  documentNumber: string | null
  occurredAt: string
  /** Solo en `ADJUSTMENT`. */
  reason: AdjustmentReason | null
  notes: string | null
}

export const STOCK_MOVEMENT_LABELS: Readonly<Record<StockMovementKind, string>> = {
  INITIAL: t('movement_INITIAL'), OPENING: t('movement_OPENING'), PURCHASE: t('movement_PURCHASE'),
  SALES_INVOICE: t('movement_SALES_INVOICE'), ADJUSTMENT: t('movement_ADJUSTMENT'),
}

export type ProductSummary = { total: number; products: number; services: number; lowOrOutOfStock: number }

export type ProductListParams = {
  companyId: number
  page?: number
  size?: number
  q?: string
  /** Código de barras o SKU exacto. Puede devolver varios: el código de barras no es único. */
  code?: string
  type?: ProductType
  stockStatus?: StockStatus
  status?: ProductStatus
  sort?: 'name,asc' | 'createdAt,desc'
}

export const PRODUCT_TYPES = ['PRODUCT', 'SERVICE'] as const satisfies readonly ProductType[]
export const STOCK_STATUSES = ['AVAILABLE', 'AT_MINIMUM', 'LOW', 'OUT_OF_STOCK'] as const satisfies readonly StockStatus[]
export const PRODUCT_STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly ProductStatus[]
export const TAX_RATES = ['18.00', '16.00', '0.00'] as const satisfies readonly TaxRate[]
export const TAX_OPTIONS = [...TAX_RATES, EXEMPT] as const satisfies readonly TaxOption[]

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
/** Opción del desplegable → la tasa que se usa en el cálculo. */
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
