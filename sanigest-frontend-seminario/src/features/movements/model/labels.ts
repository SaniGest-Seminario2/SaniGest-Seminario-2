import type { Schemas } from '@/shared/api'
import { translator, type Translator } from '@/shared/i18n'
import type { MovementType } from './types'

const t = translator('movements')

/** billing-service's `MovementCategory`: a code, whose name each reader sees in their language. */
export type MovementCategory = NonNullable<Schemas['MovementBody']['category']>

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

export const categoryLabel = (category: MovementCategory, text: Translator<'movements'> = t): string => text(`category_${category}`)

/** What the movement is for: what a person wrote, or the system's sentence with the number of the invoice or purchase. */
export const conceptLabel = (
  { concept, conceptCode, sourceNumber }: Pick<Schemas['MovementBody'], 'concept' | 'conceptCode' | 'sourceNumber'>,
  text: Translator<'movements'> = t,
): string => (conceptCode ? text(`concept_${conceptCode}`, { number: sourceNumber ?? '' }) : concept ?? '')
