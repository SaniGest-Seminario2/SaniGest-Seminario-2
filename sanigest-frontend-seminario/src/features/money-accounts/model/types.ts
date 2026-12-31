import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('movements')

export const MONEY_ACCOUNT_TYPES = ['CASH', 'BANK', 'CARD'] as const
export type MoneyAccountType = (typeof MONEY_ACCOUNT_TYPES)[number]
export const ACCOUNT_TYPE_LABELS: Readonly<Record<MoneyAccountType, string>> = {
  CASH: t('account_CASH'), BANK: t('account_BANK'), CARD: t('account_CARD'),
}
/** The company's money account. It is not deleted: an inactive one accepts no new movements. */
export type MoneyAccount = Schemas['MoneyAccountBody']
/** What the account had at the start of that day. */
export type StartingBalance = { amount: string; date: string }
/** Account with its balances in the queried period. They can be negative. */
export type AccountBalance = Schemas['AccountBalanceBody']
/** Account cited by a movement, with its current name. */
export type MoneyAccountRef = Schemas['MoneyAccountBody.Ref']
