import { conceptLabel } from '@/services/movements/labels'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { AccountMovement } from '@/types/reconciliation'

const t = translator('reconciliation')

export const CONFLICT = t('conflict')

/** `"+ RD$ 100.00"`, `"− RD$ 25.00"`. */
export const signedMoney = (amount: string) =>
  (amount.startsWith('-') ? `− ${formatMoney(amount.slice(1))}` : `+ ${formatMoney(amount)}`)

/** `"REC-000012 · Cobro de FAC-000031 · Ana Pérez · 15/12/2026"`. */
export const movementText = (accountMovement: AccountMovement) =>
  [accountMovement.number, conceptLabel(accountMovement), accountMovement.party, formatBusinessDate(accountMovement.date)].filter(Boolean).join(' · ')

/** A 400 carries the reason per field (`movementIds: …`): here the reason is enough. */
export function reconciliationError(error: unknown): string {
  const [reason] = isApiError(error) && error.status === 400 ? Object.values(error.fieldErrors) : []
  return reason ?? getErrorMessage(error, { 409: CONFLICT })
}
