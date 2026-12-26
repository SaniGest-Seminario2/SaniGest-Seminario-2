import { z } from 'zod'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { compareQuantities, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import {
  categoriesOf, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUSES, PRODUCT_TYPES, PRODUCT_UNIT_LABELS, TAX_OPTIONS, unitsOf,
  type ProductCategory, type ProductUnit,
} from './types'

export const NAME_MAX = 200
export const SKU_MAX = 50
export const BARCODE_MAX = 50
export const DESCRIPTION_MAX = 1000
export const LOCATION_MAX = 150

export const QUANTITY_MESSAGE = 'Debe ser una cantidad válida, mayor o igual que 0'
export const MAX_BELOW_MIN = 'Debe ser mayor o igual que el stock mínimo'
export const PRICE_POSITIVE = 'Debe ser mayor que 0'
/** Códigos sin espacios, como `ProductPolicy`. */
const SKU_PATTERN = /^[A-Za-z0-9._/-]+$/
const BARCODE_PATTERN = /^[A-Za-z0-9-]+$/
export const SKU_MESSAGE = 'Solo admite letras, números, punto, guion, guion bajo y /'
export const BARCODE_MESSAGE = 'Solo admite letras, números y guiones'
export const TYPE_MISMATCH = 'No corresponde al tipo de artículo'
export const decimalsMessage = (n: number) =>
  n === 0 ? 'Debe ser un número entero' : `Debe tener como máximo ${n} ${n === 1 ? 'decimal' : 'decimales'}`

const keysOf = <K extends string>(labels: Readonly<Record<K, string>>) => Object.keys(labels) as [K, ...K[]]

const money = z.string().min(1, REQUIRED)
  .refine((v) => v === '' || NORMALIZED_MONEY.test(v), 'Debe ser un monto válido, mayor o igual que 0, con 2 decimales')

/** Los campos que dependen del tipo o del control de inventario se validan abajo, solo cuando están a la vista. */
const fieldsSchema = z.object({
  type: z.enum(PRODUCT_TYPES, { error: REQUIRED }),
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  sku: optionalText(SKU_MAX).refine((v) => v === '' || SKU_PATTERN.test(v), SKU_MESSAGE),
  category: z.union([z.literal(''), z.enum(keysOf<ProductCategory>(PRODUCT_CATEGORY_LABELS))], { error: 'Categoría no válida' }),
  barcode: z.string().trim(),
  unit: z.enum(keysOf<ProductUnit>(PRODUCT_UNIT_LABELS), { error: 'Unidad no válida' }),
  description: optionalText(DESCRIPTION_MAX),
  cost: money,
  price: money.refine((v) => !/^0+\.00$/.test(v), PRICE_POSITIVE),
  taxRate: z.enum(TAX_OPTIONS, { error: 'ITBIS no válido' }),
  trackInventory: z.boolean(),
  initialStock: z.string().trim(),
  minStock: z.string().trim(),
  maxStock: z.string().trim(),
  location: z.string().trim(),
  mainSupplierId: z.string(),
  status: z.enum(PRODUCT_STATUSES, { error: REQUIRED }),
  availableForSale: z.boolean(),
  availableForPurchase: z.boolean(),
})

/**
 * Reglas del contrato, compartidas por el formulario y el mock. `quantityDecimals` viene de la configuración de la
 * empresa.
 */
export const productSchema = (quantityDecimals: number) => fieldsSchema.superRefine((v, ctx) => {
  const fail = (field: keyof typeof v, message: string) => ctx.addIssue({ code: 'custom', path: [field], message })

  if (v.category === '') fail('category', REQUIRED)
  else if (!categoriesOf(v.type).includes(v.category)) fail('category', TYPE_MISMATCH)
  if (!unitsOf(v.type).includes(v.unit)) fail('unit', TYPE_MISMATCH)
  if (v.type !== 'PRODUCT') return
  if (v.barcode.length > BARCODE_MAX) fail('barcode', maxLengthMessage(BARCODE_MAX))
  else if (v.barcode !== '' && !BARCODE_PATTERN.test(v.barcode)) fail('barcode', BARCODE_MESSAGE)
  if (!v.trackInventory) return

  if (v.location.length > LOCATION_MAX) fail('location', maxLengthMessage(LOCATION_MAX))
  const valid: { initialStock?: string; minStock?: string; maxStock?: string } = {}
  for (const field of ['initialStock', 'minStock', 'maxStock'] as const) {
    if (v[field] === '') {
      // Sin mínimo no hay aviso de existencias bajas.
      if (field === 'minStock') fail(field, REQUIRED)
      continue
    }
    const value = normalizeQuantity(v[field])
    if (value === null) fail(field, QUANTITY_MESSAGE)
    else if (quantityScale(value) > quantityDecimals) fail(field, decimalsMessage(quantityDecimals))
    else valid[field] = value
  }
  if (valid.minStock !== undefined && valid.maxStock !== undefined && compareQuantities(valid.maxStock, valid.minStock) < 0) {
    fail('maxStock', MAX_BELOW_MIN)
  }
})

export type ProductFormInput = z.input<typeof fieldsSchema>
export type ProductFormOutput = z.output<typeof fieldsSchema>

/** Control de inventario de un producto nuevo, o de uno que empieza a controlarse. */
export const INVENTORY_DEFAULTS = { trackInventory: true, initialStock: '0', minStock: '5', maxStock: '', location: '' }

export const PRODUCT_FORM_DEFAULTS: ProductFormInput = {
  type: 'PRODUCT', name: '', sku: '', category: '', barcode: '', unit: 'UNIT', description: '',
  // El precio empieza vacío: es obligatorio y mayor que 0.
  cost: '0.00', price: '', taxRate: '18.00',
  ...INVENTORY_DEFAULTS,
  mainSupplierId: '', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
}

export const PRODUCT_FORM_FIELDS = Object.keys(PRODUCT_FORM_DEFAULTS) as (keyof ProductFormInput)[]
/** En la edición no hay existencia inicial: un error del servidor en ese campo va al aviso general. */
export const PRODUCT_EDIT_FIELDS = PRODUCT_FORM_FIELDS.filter((field) => field !== 'initialStock')

/** 409 por el único campo único; el servidor no lo distingue del de versión. */
export const DUPLICATE_SKU = 'Ya existe un artículo con este SKU en la empresa.'
