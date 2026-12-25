import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { NOTES_MAX, REFERENCE_MAX, REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { METHODS_WITH_REFERENCE } from '@/features/shared-ledger/model/types'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import {
  MANUAL_CATEGORIES, MOVEMENT_ACCOUNTS, MOVEMENT_TYPES, PAYMENT_METHODS,
  type CreateMovementRequest, type MovementAccount, type MovementType, type PaymentMethod,
} from './types'

export { NOTES_MAX, REFERENCE_MAX }
/** Límites de `MovementPolicy` en billing-service. */
export const CONCEPT_MAX = 200
export const PARTY_MAX = 200
export const SAME_ACCOUNT = 'Selecciona una cuenta diferente.'

export type MovementFormValues = {
  type: MovementType
  date: string
  category: string
  concept: string
  method: PaymentMethod
  /** `MovementAccount`, o vacía hasta elegirla. */
  account: string
  destinationAccount: string
  party: string
  reference: string
  /** Normalizado (`"1234.50"`) o vacío. */
  amount: string
  notes: string
}

const isAccount = (value: string) => (MOVEMENT_ACCOUNTS as readonly string[]).includes(value)

/** Reglas del contrato, compartidas por el formulario y el mock. Lo que el tipo oculta no se valida. */
export const movementSchema = ({ today }: { today: string }) => z.object({
  type: z.enum(MOVEMENT_TYPES, { error: REQUIRED }),
  date: z.string(),
  category: z.string(),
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

  if (!isAccount(v.account)) fail('account', REQUIRED)
  if (transfer) {
    if (!isAccount(v.destinationAccount)) fail('destinationAccount', REQUIRED)
    else if (v.destinationAccount === v.account) fail('destinationAccount', SAME_ACCOUNT)
  } else {
    if (!MANUAL_CATEGORIES[v.type].includes(v.category)) fail('category', REQUIRED)
    if (METHODS_WITH_REFERENCE.includes(v.method) && v.reference === '') fail('reference', REFERENCE_REQUIRED)
  }

  if (v.amount === '') fail('amount', REQUIRED)
  else if (!NORMALIZED_MONEY.test(v.amount)) fail('amount', 'Debe ser un monto válido con 2 decimales')
  else if (toCents(v.amount) <= 0n) fail('amount', AMOUNT_POSITIVE)
})

export type MovementFormOutput = z.output<ReturnType<typeof movementSchema>>

export const movementFormDefaults = (today: string): MovementFormValues => ({
  type: 'INCOME', date: today, category: MANUAL_CATEGORIES.INCOME[0], concept: '', method: 'CASH', account: '',
  destinationAccount: '', party: '', reference: '', amount: '', notes: '',
})

/** Formulario validado → cuerpo del `POST`: sin los campos que el tipo oculta y con `null` en lo opcional vacío. */
export function toMovementRequest(v: MovementFormOutput): CreateMovementRequest {
  const common = {
    date: v.date, concept: v.concept, account: v.account as MovementAccount, reference: v.reference || null,
    amount: v.amount, notes: v.notes || null,
  }
  return v.type === 'INTERNAL_TRANSFER'
    ? { ...common, type: v.type, destinationAccount: v.destinationAccount as MovementAccount }
    : { ...common, type: v.type, category: v.category, method: v.method, party: v.party || null }
}

const COMMON_FIELDS = ['type', 'date', 'concept', 'account', 'reference', 'amount', 'notes'] as const satisfies readonly Path<MovementFormValues>[]
/** Campos visibles según el tipo: los errores 400 de los demás van al aviso general. */
export const visibleFields = (type: MovementType): readonly Path<MovementFormValues>[] =>
  [...COMMON_FIELDS, ...(type === 'INTERNAL_TRANSFER' ? ['destinationAccount'] as const : ['category', 'method', 'party'] as const)]
