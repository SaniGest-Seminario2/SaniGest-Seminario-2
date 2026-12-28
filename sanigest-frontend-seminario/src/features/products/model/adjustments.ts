import { decimalsMessage } from '@/shared/forms/decimalFields'
import { compareQuantities, normalizeQuantity, quantityScale, subtractQuantities } from '@/shared/lib/quantity'

/** Ajustes de existencias: reglas de `StockAdjustmentPolicy`, compartidas por las pantallas y el mock. */

export const ADJUSTMENT_REASONS = ['COUNT', 'DAMAGE', 'LOSS', 'CORRECTION'] as const
export type AdjustmentReason = (typeof ADJUSTMENT_REASONS)[number]
export const ADJUSTMENT_REASON_LABELS: Readonly<Record<AdjustmentReason, string>> = {
  COUNT: 'Conteo físico', DAMAGE: 'Daño o vencimiento', LOSS: 'Pérdida o robo', CORRECTION: 'Corrección de un error',
}

export type AdjustStockRequest = {
  reason: AdjustmentReason
  notes: string | null
  /** `expectedStock`: las existencias que vio quien contó. Si ya son otras, el servidor rechaza la línea. */
  lines: { productId: string; expectedStock: string; countedStock: string }[]
}
export type StockAdjustment = { id: string; number: string; countedProducts: number; changedProducts: number; createdAt: string }

export const ADJUSTMENT_NOTES_MAX = 500
export const ADJUSTMENT_MAX_LINES = 200
export const COUNTED_INVALID = 'Debe ser una cantidad válida, mayor o igual que 0'
export const NOTES_REQUIRED = 'Explica el motivo del ajuste'
export const NO_CHANGE = 'Es igual a las existencias actuales'
export const ONLY_DECREASES = 'Con este motivo debe ser menor que las existencias actuales'

/** Un conteo puede confirmar que no hay diferencias; los demás motivos, no. */
export const needsDifference = (reason: AdjustmentReason) => reason !== 'COUNT'

/** Problema de la cantidad contada, o null. Las existencias pueden tener más decimales que la configuración actual. */
export function countedProblem(text: string, expected: string, reason: AdjustmentReason, quantityDecimals: number): string | null {
  const counted = normalizeQuantity(text)
  if (counted === null) return COUNTED_INVALID
  const decimals = Math.max(quantityDecimals, quantityScale(expected))
  if (quantityScale(counted) > decimals) return decimalsMessage(decimals)
  if (!needsDifference(reason)) return null
  const difference = compareQuantities(counted, expected)
  if (difference === 0) return NO_CHANGE
  return difference > 0 && (reason === 'DAMAGE' || reason === 'LOSS') ? ONLY_DECREASES : null
}

/** Contado − esperado, con signo como en el historial: `"-2.5"`, `"3"`, `"0"`. */
export const stockDifference = (counted: string, expected: string) =>
  (compareQuantities(counted, expected) < 0 ? `-${subtractQuantities(expected, counted)}` : subtractQuantities(counted, expected))
