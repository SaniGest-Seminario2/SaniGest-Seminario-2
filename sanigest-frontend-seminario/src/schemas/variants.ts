import { decimalsMessage, MONEY_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { ATTRIBUTE_TEXT_MAX, foldText, VARIANTS_MAX } from '@/services/products/variants'
import type { ProductAttribute } from '@/types/products'
import {
  BARCODE_MAX, BARCODE_MESSAGE, BARCODE_PATTERN, PRICE_POSITIVE, QUANTITY_MESSAGE, SKU_MAX, SKU_MESSAGE, SKU_PATTERN,
} from './products'

const t = translator('products')

/** A chosen combination, as typed. What is empty comes from the parent. */
export type VariantDraft = { values: string[]; sku: string; barcode: string; cost: string; price: string; initialStock: string }
export const EMPTY_DRAFT: Omit<VariantDraft, 'values'> = { sku: '', barcode: '', cost: '', price: '', initialStock: '' }

export type VariantsFormValues = {
  attributes: readonly ProductAttribute[]
  /** Only the chosen ones. */
  variants: readonly VariantDraft[]
  trackInventory: boolean
  minStock: string
}

/** The problem of each field, with the path the server would use: `variants[2].sku`. */
export type VariantProblems = Readonly<Record<string, string>>

function quantityProblem(text: string, decimals: number): string | null {
  const value = normalizeQuantity(text)
  if (value === null) return QUANTITY_MESSAGE
  return quantityScale(value) > decimals ? decimalsMessage(decimals) : null
}

function codeProblem(code: string, max: number, pattern: RegExp, message: string): string | null {
  if (code === '') return null
  return code.length > max ? maxLengthMessage(max) : pattern.test(code) ? null : message
}

function moneyProblem(text: string, positive = false): string | null {
  if (text.trim() === '') return null
  const value = normalizeMoney(text)
  if (value === null) return MONEY_MESSAGE
  return positive && value === '0.00' ? PRICE_POSITIVE : null
}

/** @param room how many more variants the item accepts */
export function variantProblems({ attributes, variants, trackInventory, minStock }: VariantsFormValues, quantityDecimals: number, room = VARIANTS_MAX): VariantProblems {
  const problems: Record<string, string> = {}
  const add = (field: string, problem: string | null) => { if (problem && !(field in problems)) problems[field] = problem }
  const names = attributes.map(({ name }) => foldText(name))
  attributes.forEach(({ name, values }, index) => {
    const field = `attributes[${index}]`
    if (name === '') add(`${field}.name`, REQUIRED)
    else if (name.length > ATTRIBUTE_TEXT_MAX) add(`${field}.name`, maxLengthMessage(ATTRIBUTE_TEXT_MAX))
    else if (names.indexOf(names[index]) < index) add(`${field}.name`, t('attributeRepeated'))
    if (values.length === 0) add(`${field}.values`, REQUIRED)
    else if (values.some((value) => value.length > ATTRIBUTE_TEXT_MAX)) add(`${field}.values`, maxLengthMessage(ATTRIBUTE_TEXT_MAX))
  })
  if (Object.keys(problems).length === 0) {
    if (variants.length === 0) add('variants', t('chooseVariants'))
    else if (variants.length > room) add('variants', t('tooManyVariants', { count: room }))
  }
  const skus = variants.map(({ sku }) => sku.trim().toLowerCase())
  variants.forEach((variant, index) => {
    const field = `variants[${index}]`
    add(`${field}.sku`, codeProblem(variant.sku.trim(), SKU_MAX, SKU_PATTERN, SKU_MESSAGE))
    if (skus[index] !== '' && skus.indexOf(skus[index]) < index) add(`${field}.sku`, t('skuRepeated'))
    add(`${field}.barcode`, codeProblem(variant.barcode.trim(), BARCODE_MAX, BARCODE_PATTERN, BARCODE_MESSAGE))
    add(`${field}.cost`, moneyProblem(variant.cost))
    add(`${field}.price`, moneyProblem(variant.price, true))
    if (trackInventory && variant.initialStock.trim() !== '') add(`${field}.initialStock`, quantityProblem(variant.initialStock, quantityDecimals))
  })
  if (trackInventory) add('minStock', minStock.trim() === '' ? REQUIRED : quantityProblem(minStock, quantityDecimals))
  return problems
}
