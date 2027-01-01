import { z } from 'zod'
import { decimalsMessage, MONEY_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { compareQuantities, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import {
  categoriesOf, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUSES, PRODUCT_TYPES, PRODUCT_UNIT_LABELS, TAX_OPTIONS, TRACKINGS, unitsOf,
  type ProductCategory, type ProductUnit,
} from '@/types/products'

const t = translator('products')
const common = translator('common')

export const NAME_MAX = 200
export const SKU_MAX = 50
export const BARCODE_MAX = 50
export const DESCRIPTION_MAX = 1000
export const LOCATION_MAX = 150
/** Limit of `WarrantyMonths`. */
export const WARRANTY_MAX = 120

export const QUANTITY_MESSAGE = t('invalidStock')
export const MAX_BELOW_MIN = t('maxBelowMin')
export const PRICE_POSITIVE = common('amountPositive')
/** Codes without spaces, like `ProductPolicy`. */
const SKU_PATTERN = /^[A-Za-z0-9._/-]+$/
const BARCODE_PATTERN = /^[A-Za-z0-9-]+$/
export const SKU_MESSAGE = t('invalidSku')
export const BARCODE_MESSAGE = t('invalidBarcode')
export const TYPE_MISMATCH = t('typeMismatch')

const keysOf = <K extends string>(labels: Readonly<Record<K, string>>) => Object.keys(labels) as [K, ...K[]]

const money = z.string().min(1, REQUIRED)
  .refine((value) => value === '' || NORMALIZED_MONEY.test(value), MONEY_MESSAGE)

/** The fields that depend on the type or on the inventory tracking are validated below, only when they are in view. */
const fieldsSchema = z.object({
  type: z.enum(PRODUCT_TYPES, { error: REQUIRED }),
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  sku: optionalText(SKU_MAX).refine((value) => value === '' || SKU_PATTERN.test(value), SKU_MESSAGE),
  category: z.union([z.literal(''), z.enum(keysOf<ProductCategory>(PRODUCT_CATEGORY_LABELS))], { error: common('invalidCategory') }),
  barcode: z.string().trim(),
  unit: z.enum(keysOf<ProductUnit>(PRODUCT_UNIT_LABELS), { error: t('invalidUnit') }),
  description: optionalText(DESCRIPTION_MAX),
  cost: money,
  price: money.refine((value) => !/^0+\.00$/.test(value), PRICE_POSITIVE),
  taxRate: z.enum(TAX_OPTIONS, { error: t('invalidTax') }),
  trackInventory: z.boolean(),
  tracking: z.enum(TRACKINGS),
  /** Whole months. Empty: no warranty. */
  warrantyMonths: z.string().trim(),
  initialStock: z.string().trim(),
  /** Where the initial stock enters. Empty: the main one. */
  warehouseId: z.string(),
  minStock: z.string().trim(),
  maxStock: z.string().trim(),
  location: z.string().trim(),
  mainSupplierId: z.string(),
  status: z.enum(PRODUCT_STATUSES, { error: REQUIRED }),
  availableForSale: z.boolean(),
  availableForPurchase: z.boolean(),
})

/**
 * Contract rules, shared by the form and the mock. `quantityDecimals` comes from the company settings.
 */
export const productSchema = (quantityDecimals: number) => fieldsSchema.superRefine((values, context) => {
  const addProblem = (field: keyof typeof values, message: string) => context.addIssue({ code: 'custom', path: [field], message })

  if (values.category === '') addProblem('category', REQUIRED)
  else if (!categoriesOf(values.type).includes(values.category)) addProblem('category', TYPE_MISMATCH)
  if (!unitsOf(values.type).includes(values.unit)) addProblem('unit', TYPE_MISMATCH)
  if (values.type !== 'PRODUCT') return
  if (values.barcode.length > BARCODE_MAX) addProblem('barcode', maxLengthMessage(BARCODE_MAX))
  else if (values.barcode !== '' && !BARCODE_PATTERN.test(values.barcode)) addProblem('barcode', BARCODE_MESSAGE)
  if (!values.trackInventory) return

  if (values.tracking === 'SERIAL' && values.warrantyMonths !== '' && !(/^\d{1,3}$/.test(values.warrantyMonths) && Number(values.warrantyMonths) >= 1 && Number(values.warrantyMonths) <= WARRANTY_MAX)) {
    addProblem('warrantyMonths', t('warrantyInvalid', { max: WARRANTY_MAX }))
  }
  if (values.location.length > LOCATION_MAX) addProblem('location', maxLengthMessage(LOCATION_MAX))
  const valid: { initialStock?: string; minStock?: string; maxStock?: string } = {}
  for (const field of ['initialStock', 'minStock', 'maxStock'] as const) {
    if (values[field] === '') {
      // Without a minimum there is no low stock notice.
      if (field === 'minStock') addProblem(field, REQUIRED)
      continue
    }
    const value = normalizeQuantity(values[field])
    if (value === null) addProblem(field, QUANTITY_MESSAGE)
    else if (quantityScale(value) > quantityDecimals) addProblem(field, decimalsMessage(quantityDecimals))
    else valid[field] = value
  }
  if (valid.minStock !== undefined && valid.maxStock !== undefined && compareQuantities(valid.maxStock, valid.minStock) < 0) {
    addProblem('maxStock', MAX_BELOW_MIN)
  }
})

export type ProductFormInput = z.input<typeof fieldsSchema>
export type ProductFormOutput = z.output<typeof fieldsSchema>

/** Inventory tracking of a new product, or of one that starts being tracked. */
export const INVENTORY_DEFAULTS: Pick<ProductFormInput, 'trackInventory' | 'tracking' | 'warrantyMonths' | 'initialStock' | 'warehouseId' | 'minStock' | 'maxStock' | 'location'> =
  { trackInventory: true, tracking: 'NONE', warrantyMonths: '', initialStock: '0', warehouseId: '', minStock: '5', maxStock: '', location: '' }

export const PRODUCT_FORM_DEFAULTS: ProductFormInput = {
  type: 'PRODUCT', name: '', sku: '', category: '', barcode: '', unit: 'UNIT', description: '',
  // The price starts empty: it is required and greater than 0.
  cost: '0.00', price: '', taxRate: '18.00',
  ...INVENTORY_DEFAULTS,
  mainSupplierId: '', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
}

export const PRODUCT_FORM_FIELDS = Object.keys(PRODUCT_FORM_DEFAULTS) as (keyof ProductFormInput)[]
/** In the edit there is no initial stock: a server error on that field goes to the general notice. */
export const PRODUCT_EDIT_FIELDS = PRODUCT_FORM_FIELDS.filter((field) => field !== 'initialStock' && field !== 'warehouseId')

/** 409 because of the only unique field; the server does not tell it apart from the version one. */
export const DUPLICATE_SKU = t('duplicateSku')
