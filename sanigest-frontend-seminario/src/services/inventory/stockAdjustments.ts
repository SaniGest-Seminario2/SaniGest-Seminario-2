import type { Schemas } from '@/types/api'
import { decimalsMessage } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { compareQuantities, normalizeQuantity, quantityScale, subtractQuantities } from '@/shared/lib/quantity'

const t = translator('products')

/** Stock adjustments: rules of `StockAdjustmentPolicy`, shared by the screens and the mock. */

export const ADJUSTMENT_REASONS = ['COUNT', 'DAMAGE', 'LOSS', 'EXPIRED', 'CORRECTION'] as const
export type AdjustmentReason = (typeof ADJUSTMENT_REASONS)[number]
export const ADJUSTMENT_REASON_LABELS: Readonly<Record<AdjustmentReason, string>> = {
  COUNT: t('reason_COUNT'), DAMAGE: t('reason_DAMAGE'), LOSS: t('reason_LOSS'), EXPIRED: t('reason_EXPIRED'),
  CORRECTION: t('reason_CORRECTION'),
}

export type AdjustStockRequest = {
  reason: AdjustmentReason
  notes: string | null
  /** Without it, the default one. */
  warehouseId?: string
  /** `expectedStock`: the stock whoever counted saw. If it is already different, the server rejects the line. */
  lines: AdjustedLine[]
}
/** A product controlled by lot is counted lot by lot. `expiresOn` replaces the date of the lot in every warehouse. */
export type AdjustedLine = { productId: string; lot?: string; expiresOn?: string; expectedStock: string; countedStock: string }

/** What was typed in a count for a product, or for one of its lots. */
export type CountEntry = {
  key: string
  productId: string
  sku: string
  name: string
  /** Or its serial number. `null`: the units without a lot of a product controlled by lot. Absent if it has neither. */
  lot?: string | null
  expiresOn?: string
  /** SaniGest did not have it in the warehouse. */
  isNewLot?: boolean
  /** The stock that was visible when typing started. */
  expected: string
  text: string
  serverError?: string
}
export type StockAdjustment = Schemas['StockAdjustmentBody']

export const ADJUSTMENT_NOTES_MAX = 500
export const ADJUSTMENT_MAX_LINES = 200
export const COUNTED_INVALID = t('invalidStock')
export const NOTES_REQUIRED = t('explainReason')
export const NO_CHANGE = t('noChange')
export const ONLY_DECREASES = t('onlyDecreases')

/** A count can confirm that there are no differences; the other reasons cannot. */
export const needsDifference = (reason: AdjustmentReason) => reason !== 'COUNT'

/** Problem of the counted quantity, or null. The stock may have more decimals than the current settings. */
export function countedProblem(text: string, expected: string, reason: AdjustmentReason, quantityDecimals: number): string | null {
  const counted = normalizeQuantity(text)
  if (counted === null) return COUNTED_INVALID
  const decimals = Math.max(quantityDecimals, quantityScale(expected))
  if (quantityScale(counted) > decimals) return decimalsMessage(decimals)
  if (!needsDifference(reason)) return null
  const difference = compareQuantities(counted, expected)
  if (difference === 0) return NO_CHANGE
  return difference > 0 && reason !== 'CORRECTION' ? ONLY_DECREASES : null
}

/** A serial number is there or not: it is a lot of a single unit. */
export const serialLine = (productId: string, serial: string, enters: boolean): AdjustedLine =>
  ({ productId, lot: serial, expectedStock: enters ? '0' : '1', countedStock: enters ? '1' : '0' })

/** Between the ones SaniGest has and the ones that are there. */
export const serialDifferences = (known: readonly string[], present: readonly string[]) => ({
  missing: known.filter((serial) => !present.includes(serial)), added: present.filter((serial) => !known.includes(serial)),
})

/** Only the differences are recorded; without them, one serial number is enough to record that the product was counted. */
export function countSerials(
  { productId, sku, productName }: { productId: string; sku: string; productName: string }, known: readonly string[], present: readonly string[],
): CountEntry[] {
  const toSerialEntry = (serial: string, expected: string, text: string): CountEntry =>
    ({ key: `${productId}:${serial}`, productId, sku, name: productName, lot: serial, expected, text })
  const { missing, added } = serialDifferences(known, present)
  const entries = [...missing.map((serial) => toSerialEntry(serial, '1', '0')), ...added.map((serial) => toSerialEntry(serial, '0', '1'))]
  return entries.length === 0 && known.length > 0 ? [toSerialEntry(known[0], '1', '1')] : entries
}

/** The ones scanned in an earlier count that was not recorded yet. */
export function scannedBefore(known: readonly string[], entries: readonly CountEntry[]): string[] {
  if (entries.length === 0) return []
  const missing = entries.filter((entry) => entry.text === '0').map((entry) => entry.lot)
  return [...known.filter((serial) => !missing.includes(serial)), ...entries.flatMap((entry) => (entry.expected === '0' && entry.lot ? [entry.lot] : []))]
}

/** Counted − expected, signed as in the history: `"-2.5"`, `"3"`, `"0"`. */
export const stockDifference = (counted: string, expected: string) =>
  (compareQuantities(counted, expected) < 0 ? `-${subtractQuantities(expected, counted)}` : subtractQuantities(counted, expected))
