import { getErrorMessage, isApiError } from '@/shared/api'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { AccountMovement } from './types'

export const CONFLICT = 'Otra persona ya concilió esa línea o ese movimiento. Actualizamos la lista.'

/** `"+ RD$ 100.00"`, `"− RD$ 25.00"`. */
export const signedMoney = (amount: string) =>
  (amount.startsWith('-') ? `− ${formatMoney(amount.slice(1))}` : `+ ${formatMoney(amount)}`)

/** `"REC-000012 · Cobro de FAC-000031 · Ana Pérez · 15/12/2026"`. */
export const movementText = ({ number, concept, party, date }: AccountMovement) =>
  [number, concept, party, formatBusinessDate(date)].filter(Boolean).join(' · ')

/** Un 400 trae el motivo por campo (`movementIds: …`): aquí basta el motivo. */
export function reconciliationError(error: unknown): string {
  const [reason] = isApiError(error) && error.status === 400 ? Object.values(error.fieldErrors) : []
  return reason ?? getErrorMessage(error, { 409: CONFLICT })
}
