import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { NOTES_MAX, REFERENCE_MAX, REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { METHODS_WITH_REFERENCE, takesReference } from '@/features/shared-ledger/model/types'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import {
  MANUAL_CATEGORIES, MOVEMENT_CATEGORIES, MOVEMENT_TYPES, PAYMENT_METHODS, SUPPORT_MAX_BYTES, SUPPORT_TYPES, type CreateMovementRequest,
  type MovementCategory, type MovementType, type PaymentMethod,
} from './types'
import { MONEY_ACCOUNT_TYPES } from '@/features/money-accounts/model/types'

const t = translator('movements')

export { NOTES_MAX, REFERENCE_MAX }
/** Limits of billing-service's `MovementPolicy`. */
export const CONCEPT_MAX = 200
export const PARTY_MAX = 200
export const ACCOUNT_NAME_MAX = 60
export const VOID_REASON_MAX = 500
export const FILE_NAME_MAX = 150
export const SAME_ACCOUNT = t('sameAccount')

export type MovementFormValues = {
  type: MovementType
  date: string
  category: MovementCategory | ''
  concept: string
  method: PaymentMethod
  /** Id of the account, or empty until it is chosen. The server checks that it exists and is active. */
  account: string
  destinationAccount: string
  party: string
  reference: string
  /** Normalized (`"1234.50"`) or empty. */
  amount: string
  notes: string
}

export const accountSchema = z.object({
  name: z.string().trim().min(1, REQUIRED).max(ACCOUNT_NAME_MAX, maxLengthMessage(ACCOUNT_NAME_MAX)),
  type: z.enum(MONEY_ACCOUNT_TYPES, { error: REQUIRED }),
  active: z.boolean(),
})
export type AccountFormValues = z.infer<typeof accountSchema>

export const voidSchema = z.object({
  reason: z.string().trim().min(1, REQUIRED).max(VOID_REASON_MAX, maxLengthMessage(VOID_REASON_MAX)),
})

/** What prevents attaching the file, or `null`. The server also checks that the content corresponds to the type. */
export function supportProblem({ name, type, size }: Pick<File, 'name' | 'type' | 'size'>): string | null {
  if (!SUPPORT_TYPES.some((t) => t === type)) return t('supportType')
  if (size === 0) return t('supportEmpty')
  if (size > SUPPORT_MAX_BYTES) return t('supportSize')
  return name.length > FILE_NAME_MAX ? t('supportName', { max: FILE_NAME_MAX }) : null
}

/** Opening balance: it can be 0, but not negative or with a future date. */
export const startingBalanceSchema = ({ today }: { today: string }) => z.object({
  amount: z.string().min(1, REQUIRED).refine((v) => v === '' || NORMALIZED_MONEY.test(v), t('invalidAmount')),
  date: z.string().refine(isIsoDate, DATE_MESSAGE).refine((v) => !isIsoDate(v) || v <= today, DATE_IN_FUTURE),
})

/** Contract rules, shared by the form and the mock. What the type hides is not validated. */
export const movementSchema = ({ today }: { today: string }) => z.object({
  type: z.enum(MOVEMENT_TYPES, { error: REQUIRED }),
  date: z.string(),
  category: z.enum(['', ...MOVEMENT_CATEGORIES], { error: REQUIRED }),
  concept: z.string().trim().min(1, REQUIRED).max(CONCEPT_MAX, maxLengthMessage(CONCEPT_MAX)),
  method: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  account: z.string(),
  destinationAccount: z.string(),
  party: optionalText(PARTY_MAX),
  reference: optionalText(REFERENCE_MAX),
  amount: z.string(),
  notes: optionalText(NOTES_MAX),
}).superRefine((v, ctx) => {
  const fail = (path: keyof MovementFormValues, message: string) => ctx.addIssue({ code: 'custom', path: [path], message })
  const transfer = v.type === 'INTERNAL_TRANSFER'

  if (!isIsoDate(v.date)) fail('date', DATE_MESSAGE)
  else if (v.date > today) fail('date', DATE_IN_FUTURE)

  if (v.account === '') fail('account', REQUIRED)
  if (transfer) {
    if (v.destinationAccount === '') fail('destinationAccount', REQUIRED)
    else if (v.destinationAccount === v.account) fail('destinationAccount', SAME_ACCOUNT)
  } else {
    if (!(MANUAL_CATEGORIES[v.type] as readonly string[]).includes(v.category)) fail('category', REQUIRED)
    if (METHODS_WITH_REFERENCE.includes(v.method) && v.reference === '') fail('reference', REFERENCE_REQUIRED)
  }

  if (v.amount === '') fail('amount', REQUIRED)
  else if (!NORMALIZED_MONEY.test(v.amount)) fail('amount', t('invalidAmount'))
  else if (toCents(v.amount) <= 0n) fail('amount', AMOUNT_POSITIVE)
})

export type MovementFormOutput = z.output<ReturnType<typeof movementSchema>>

export const movementFormDefaults = (today: string): MovementFormValues => ({
  type: 'INCOME', date: today, category: MANUAL_CATEGORIES.INCOME[0], concept: '', method: 'CASH', account: '',
  destinationAccount: '', party: '', reference: '', amount: '', notes: '',
})

/** Validated form → body of the `POST`: without the fields the type hides and with `null` in what is optional and empty. */
export function toMovementRequest(v: MovementFormOutput): CreateMovementRequest {
  const hasReference = v.type === 'INTERNAL_TRANSFER' || takesReference(v.method)
  const common = {
    date: v.date, concept: v.concept, account: v.account, reference: (hasReference && v.reference) || null,
    amount: v.amount, notes: v.notes || null,
  }
  return v.type === 'INTERNAL_TRANSFER'
    ? { ...common, type: v.type, destinationAccount: v.destinationAccount }
    : { ...common, type: v.type, category: v.category as MovementCategory, method: v.method, party: v.party || null }
}

const COMMON_FIELDS = ['type', 'date', 'concept', 'account', 'reference', 'amount', 'notes'] as const satisfies readonly Path<MovementFormValues>[]
/** Visible fields according to the type: the others' 400 errors go to the general notice. */
export const visibleFields = (type: MovementType): readonly Path<MovementFormValues>[] =>
  [...COMMON_FIELDS, ...(type === 'INTERNAL_TRANSFER' ? ['destinationAccount'] as const : ['category', 'method', 'party'] as const)]
