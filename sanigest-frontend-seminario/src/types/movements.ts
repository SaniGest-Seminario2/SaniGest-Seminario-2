import { PAYMENT_METHODS, type PaymentMethod } from './sharedLedger'
import type { Schemas } from './api'
import { translator } from '@/shared/i18n'

const t = translator('movements')

/**
 * Income and expenses contract (billing-service's movement.proto). If something
 * changes, this file and the mock (src/mocks/movements.ts) are updated in the same PR.
 */

export { PAYMENT_METHODS, type PaymentMethod }

export const MOVEMENT_TYPES = ['INCOME', 'EXPENSE', 'INTERNAL_TRANSFER'] as const
export type MovementType = (typeof MOVEMENT_TYPES)[number]
export const MOVEMENT_ORIGINS = ['COLLECTION', 'CASH_SALE', 'SUPPLIER_PAYMENT', 'CASH_PURCHASE', 'CREDIT_NOTE_REFUND', 'SUPPLIER_NOTE',
  'MANUAL'] as const
export type MovementOrigin = (typeof MOVEMENT_ORIGINS)[number]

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
  | (CreateCommon & {
    type: 'INCOME' | 'EXPENSE'; category: MovementCategory; method: PaymentMethod; party: string | null
    /** Only with `TAX_PAYMENT`. */
    taxType?: MovementTaxType
  })
  | (CreateCommon & { type: 'INTERNAL_TRANSFER'; destinationAccount: string })

/** billing-service's `MovementCategory`: a code, whose name each reader sees in their language. */
export type MovementCategory = NonNullable<Schemas['MovementBody']['category']>
/** Tax that a `TAX_PAYMENT` movement pays. */
export type MovementTaxType = NonNullable<Schemas['MovementDetailBody']['taxType']>
export const MOVEMENT_TAX_TYPES = ['ITBIS', 'IR17', 'IR3', 'TSS', 'ISR', 'OTHER'] as const satisfies readonly MovementTaxType[]
/** Those a person chooses. An internal transfer has none. */
export const MANUAL_CATEGORIES = {
  INCOME: ['OWNER_CONTRIBUTION', 'LOAN_RECEIVED', 'BANK_INTEREST', 'OTHER_INCOME'],
  EXPENSE: ['OWNER_WITHDRAWAL', 'LOAN_REPAYMENT', 'BANK_FEES', 'TAX_PAYMENT', 'OTHER_EXPENSE'],
  INTERNAL_TRANSFER: [],
} as const satisfies Readonly<Record<MovementType, readonly MovementCategory[]>>
export const MOVEMENT_CATEGORIES = [
  ...MANUAL_CATEGORIES.INCOME, ...MANUAL_CATEGORIES.EXPENSE, 'CUSTOMER_PAYMENT', 'CASH_SALE', 'CUSTOMER_REFUND', 'GOODS_PURCHASE',
  'SUPPLIER_REFUND', 'ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE', 'ADVERTISING', 'PROFESSIONAL_SERVICES',
  'OTHER_OPERATING_EXPENSE', 'IT_EQUIPMENT', 'FURNITURE', 'MACHINERY', 'VEHICLES', 'OTHER_ASSET', 'ASSET_REFUND',
] as const satisfies readonly MovementCategory[]
