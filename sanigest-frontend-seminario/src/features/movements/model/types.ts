import { PAYMENT_METHODS, type PaymentMethod } from '@/features/shared-ledger/model/types'
import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'
import type { MovementCategory } from './labels'

const t = translator('movements')

/**
 * Income and expenses contract (the backend's docs/movement-api.md; notes in ../api/contract.md). If something
 * changes, this file, the mock (src/mocks/movements.ts) and those notes are updated in the same PR.
 */

export { MANUAL_CATEGORIES, MOVEMENT_CATEGORIES, type MovementCategory } from './labels'
export { PAYMENT_METHODS, type PaymentMethod }

export const MOVEMENT_TYPES = ['INCOME', 'EXPENSE', 'INTERNAL_TRANSFER'] as const
export type MovementType = (typeof MOVEMENT_TYPES)[number]
export const MOVEMENT_ORIGINS = ['COLLECTION', 'CASH_SALE', 'SUPPLIER_PAYMENT', 'CASH_PURCHASE', 'CREDIT_NOTE_REFUND', 'SUPPLIER_NOTE',
  'MANUAL'] as const
export type MovementOrigin = (typeof MOVEMENT_ORIGINS)[number]
export const MONEY_ACCOUNT_TYPES = ['CASH', 'BANK', 'CARD'] as const
export type MoneyAccountType = (typeof MONEY_ACCOUNT_TYPES)[number]

export const TYPE_LABELS: Readonly<Record<MovementType, string>> = {
  INCOME: t('type_INCOME'), EXPENSE: t('type_EXPENSE'), INTERNAL_TRANSFER: t('type_INTERNAL_TRANSFER'),
}
export const ORIGIN_LABELS: Readonly<Record<MovementOrigin, string>> = {
  COLLECTION: t('origin_COLLECTION'), CASH_SALE: t('origin_CASH_SALE'), SUPPLIER_PAYMENT: t('origin_SUPPLIER_PAYMENT'),
  CASH_PURCHASE: t('origin_CASH_PURCHASE'), CREDIT_NOTE_REFUND: t('origin_CREDIT_NOTE_REFUND'), SUPPLIER_NOTE: t('origin_SUPPLIER_NOTE'),
  MANUAL: t('origin_MANUAL'),
}
/** Like the mockup: "Transferencia bancaria", so as not to confuse it with the "Transferencia interna" type. */
export const METHOD_LABELS: Readonly<Record<PaymentMethod, string>> = {
  CASH: t('method_CASH'), TRANSFER: t('method_TRANSFER'), CARD: t('method_CARD'), CHECK: t('method_CHECK'),
}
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

/** Money that actually came in or went out. It is not edited; a manual one can be voided. Money: string with 2 decimals, always positive. */
export type MovementRow = Schemas['MovementBody']

/** Types and size the supporting document accepts (billing-service's `SupportPolicy`). */
export const SUPPORT_TYPES = ['application/pdf', 'image/png', 'image/jpeg'] as const
export const SUPPORT_MAX_BYTES = 5 * 1024 * 1024
/** Data of the attached document; the file is downloaded separately. `size` in bytes. */
export type MovementSupport = Schemas['MovementDetailBody.Support']

export type DayFlow = Schemas['MovementSummaryBody.DayFlow']
export type CategoryTotal = Schemas['MovementSummaryBody.CategoryTotal']

/** Over the **whole** filter (not only the page), without internal transfers. The client does not recalculate it. */
export type MovementsSummary = Schemas['MovementSummaryBody']

export type MovementsPageData = Schemas['MovementPageBody']

export type MovementListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  from?: string
  to?: string
  type?: MovementType
  origin?: MovementOrigin
  method?: PaymentMethod
  category?: MovementCategory
}

export type MovementDetail = Schemas['MovementDetailBody']

type CreateCommon = {
  date: string
  concept: string
  /** Id of the account. */
  account: string
  reference: string | null
  amount: string
  notes: string | null
}
/** Only the fields the form shows for that type travel. */
export type CreateMovementRequest =
  | (CreateCommon & { type: 'INCOME' | 'EXPENSE'; category: MovementCategory; method: PaymentMethod; party: string | null })
  | (CreateCommon & { type: 'INTERNAL_TRANSFER'; destinationAccount: string })
