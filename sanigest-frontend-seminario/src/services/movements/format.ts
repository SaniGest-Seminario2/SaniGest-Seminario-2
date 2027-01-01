import { translator, type Translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import type { AccountBalance } from '@/types/moneyAccounts'
import type { MovementRow } from '@/types/movements'
import { accountLabel } from '@/services/shared-ledger/accountLabel'

const t = translator('movements')

const SIGNS = { INCOME: '+ ', EXPENSE: '− ', INTERNAL_TRANSFER: '' } as const

/** `"+ RD$ 54,870.00"`, `"− RD$ 21,450.00"`; an internal transfer goes without a sign. */
export const signedAmount = ({ type, amount }: Pick<MovementRow, 'type' | 'amount'>) => SIGNS[type] + formatMoney(amount)

/** Label of a voided movement, in the list and in its detail. */
export const VOIDED = t('voided')

/** `"340 KB"`, `"1.2 MB"`. */
export const fileSize = (bytes: number) =>
  (bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`)

/** An old cash operation did not store the payment method; an internal transfer does not have one (`null`). */
export const methodLabel = ({ type, method }: Pick<MovementRow, 'type' | 'method'>, text: Translator<'movements'> = t) =>
  (method ? text(`method_${method}`) : type === 'INTERNAL_TRANSFER' ? null : text('noMethod'))

/** Width of each bar (0–100, with 2 decimals) relative to the highest amount. Only the proportion becomes a `number`. */
export function barWidths(amounts: readonly string[]): number[] {
  const cents = amounts.map(toCents)
  const max = cents.reduce((left, right) => (right > left ? right : left), 1n)
  return cents.map((cents) => Number((cents * 10_000n) / max) / 100)
}

/** Toast after recording a manual movement. */
export const registeredToast = (number: string) => t('recorded', { number })

export const NO_STARTING_BALANCES = t('noStarting')
export const BEFORE_BALANCES = t('beforeBalances')
export const ONLY_DATES = t('onlyDates')

/** What must be known to read the balances: which active accounts are missing and that the other filters do not count. */
export function balanceNotes(accounts: readonly AccountBalance[], { filtered, canManage }: { filtered: boolean; canManage: boolean }): string[] {
  const missing = accounts.filter((account) => account.active && account.closingBalance === null).map((account) => accountLabel(account))
  if (accounts.every((account) => account.closingBalance === null)) {
    if (accounts.some((account) => account.startingBalance !== null)) return [BEFORE_BALANCES]
    return canManage ? [NO_STARTING_BALANCES] : []
  }
  return [
    ...(missing.length > 0 ? [t('notIncluded', { accounts: missing.join(', ') })] : []),
    ...(filtered ? [ONLY_DATES] : []),
  ]
}
