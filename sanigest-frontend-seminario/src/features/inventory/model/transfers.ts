import { decimalsMessage } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { compareQuantities, normalizeQuantity, quantityScale, subtractQuantities } from '@/shared/lib/quantity'
import type { StockTransferLine, StockTransferStatus } from '../api/transfersApi'

const t = translator('transfers')

/** Rules and texts of the transfers, shared by the screens and the mock. */

export const TRANSFER_STATUSES = ['DRAFT', 'IN_TRANSIT', 'RECEIVED', 'CANCELLED'] as const satisfies readonly StockTransferStatus[]
export const TRANSFER_STATUS_LABELS: Readonly<Record<StockTransferStatus, string>> = {
  DRAFT: t('status_DRAFT'), IN_TRANSIT: t('status_IN_TRANSIT'), RECEIVED: t('status_RECEIVED'), CANCELLED: t('status_CANCELLED'),
}
export const TRANSFER_STATUS_TONES = { DRAFT: 'neutral', IN_TRANSIT: 'warning', RECEIVED: 'success', CANCELLED: 'neutral' } as const

/** Limits of `SaveStockTransferCommand`. */
export const TRANSFER_MAX_LINES = 200
export const TRANSFER_NOTES_MAX = 500

export const pendingOf = (line: Pick<StockTransferLine, 'quantity' | 'received'>) => subtractQuantities(line.quantity, line.received)

/** The ones that have not arrived yet. */
export const pendingSerials = (line: Pick<StockTransferLine, 'serials' | 'receivedSerials'>) =>
  line.serials.filter((serial) => !line.receivedSerials.includes(serial))

/** Problem of a quantity to move, or null. */
export function quantityProblem(text: string, quantityDecimals: number): string | null {
  const quantity = normalizeQuantity(text)
  if (quantity === null || compareQuantities(quantity, '0') === 0) return t('quantityInvalid')
  return quantityScale(quantity) > quantityDecimals ? decimalsMessage(quantityDecimals) : null
}

/** What arrived of a line. Empty or 0: nothing yet. It may have as many decimals as what was sent. */
export function arrivedProblem(text: string, pending: string, quantityDecimals: number): string | null {
  if (text.trim() === '') return null
  const quantity = normalizeQuantity(text)
  if (quantity === null) return t('quantityInvalid')
  if (compareQuantities(quantity, pending) > 0) return t('onlyPending', { quantity: pending })
  const decimals = Math.max(quantityDecimals, quantityScale(pending))
  return quantityScale(quantity) > decimals ? decimalsMessage(decimals) : null
}
