import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { decimalsMessage, MONEY_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { compareQuantities, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import {
  PRODUCT_STATUSES, PRODUCT_TYPES, PRODUCT_UNIT_LABELS, TAX_OPTIONS, TRACKINGS, UNITS_BY_TYPE, unitsOf, type ProductUnit,
} from '@/types/products'

const t = translator('products')
const common = translator('common')
const server = translator('server')

export const NAME_MAX = 200
export const SKU_MAX = 50
export const BARCODE_MAX = 50
export const DESCRIPTION_MAX = 1000
export const LOCATION_MAX = 150
/** All of them but its own. */
export const OTHER_UNITS_MAX = UNITS_BY_TYPE.PRODUCT.length - 1
/** Limits of `numeric(16,6)`. */
const FACTOR_DECIMALS = 6
const FACTOR_INTEGER_DIGITS = 10
/** Limit of `WarrantyMonths`. */
export const WARRANTY_MAX = 120

export const QUANTITY_MESSAGE = t('invalidStock')
export const MAX_BELOW_MIN = t('maxBelowMin')
export const PRICE_POSITIVE = common('amountPositive')
/** Codes without spaces, like `ProductPolicy`. */
export const SKU_PATTERN = /^[A-Za-z0-9._/-]+$/
export const BARCODE_PATTERN = /^[A-Za-z0-9-]+$/
export const SKU_MESSAGE = t('invalidSku')
export const BARCODE_MESSAGE = t('invalidBarcode')
export const TYPE_MISMATCH = t('typeMismatch')

const keysOf = <K extends string>(labels: Readonly<Record<K, string>>) => Object.keys(labels) as [K, ...K[]]

const money = z.string().min(1, REQUIRED)
  .refine((value) => value === '' || NORMALIZED_MONEY.test(value), MONEY_MESSAGE)

/** Another unit it is bought or sold in. */
const unitFields = z.object({
  unit: z.enum(keysOf<ProductUnit>(PRODUCT_UNIT_LABELS), { error: t('invalidUnit') }),
  /** How many of the product's own unit it holds. */
  factor: z.string().trim(),
  barcode: z.string().trim(),
  forSale: z.boolean(),
  forPurchase: z.boolean(),
})

/** The fields that depend on the type or on the inventory tracking are validated below, only when they are in view. */
const fieldsSchema = z.object({
  type: z.enum(PRODUCT_TYPES, { error: REQUIRED }),
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  sku: optionalText(SKU_MAX).refine((value) => value === '' || SKU_PATTERN.test(value), SKU_MESSAGE),
  categoryId: z.string().min(1, REQUIRED),
  /** Empty: no brand. */
  brandId: z.string(),
  barcode: z.string().trim(),
  unit: z.enum(keysOf<ProductUnit>(PRODUCT_UNIT_LABELS), { error: t('invalidUnit') }),
  /** Besides `unit`. */
  units: z.array(unitFields),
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
  const barcodeProblem = (barcode: string) => (barcode.length > BARCODE_MAX ? maxLengthMessage(BARCODE_MAX)
    : barcode !== '' && !BARCODE_PATTERN.test(barcode) ? BARCODE_MESSAGE : null)

  if (!unitsOf(values.type).includes(values.unit)) addProblem('unit', TYPE_MISMATCH)
  if (values.type !== 'PRODUCT') return
  const invalidBarcode = barcodeProblem(values.barcode)
  if (invalidBarcode) addProblem('barcode', invalidBarcode)
  values.units.forEach(({ unit, factor, barcode }, index) => {
    const addUnitProblem = (field: 'unit' | 'factor' | 'barcode', message: string) => context.addIssue({ code: 'custom', path: ['units', index, field], message })
    const before = values.units.slice(0, index)
    if (!unitsOf('PRODUCT').includes(unit)) addUnitProblem('unit', TYPE_MISMATCH)
    else if ([values, ...before].some((other) => other.unit === unit)) addUnitProblem('unit', server('unitRepeated'))
    const holds = normalizeQuantity(factor)
    if (holds === null || holds === '0' || holds.split('.')[0].length > FACTOR_INTEGER_DIGITS) addUnitProblem('factor', common('invalidQuantity'))
    else if (quantityScale(holds) > FACTOR_DECIMALS) addUnitProblem('factor', decimalsMessage(FACTOR_DECIMALS))
    const invalid = barcodeProblem(barcode)
    if (invalid) addUnitProblem('barcode', invalid)
    else if (barcode !== '' && [values, ...before].some((other) => other.barcode.toLowerCase() === barcode.toLowerCase())) addUnitProblem('barcode', server('barcodeRepeated'))
  })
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
  type: 'PRODUCT', name: '', sku: '', categoryId: '', brandId: '', barcode: '', unit: 'UNIT', units: [], description: '',
  // The price starts empty: it is required and greater than 0.
  cost: '0.00', price: '', taxRate: '18.00',
  ...INVENTORY_DEFAULTS,
  mainSupplierId: '', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
}

export const PRODUCT_FORM_FIELDS = [
  ...Object.keys(PRODUCT_FORM_DEFAULTS),
  ...Array.from({ length: OTHER_UNITS_MAX }, (_, index) => Object.keys(unitFields.shape).map((field) => `units.${index}.${field}`)).flat(),
] as Path<ProductFormInput>[]
/** In the edit there is no initial stock: a server error on that field goes to the general notice. */
export const PRODUCT_EDIT_FIELDS = PRODUCT_FORM_FIELDS.filter((field) => field !== 'initialStock' && field !== 'warehouseId')

/** 409 because of the only unique field; the server does not tell it apart from the version one. */
export const DUPLICATE_SKU = t('duplicateSku')
