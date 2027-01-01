import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { toLineFormValues, toLineInput } from '@/services/invoices/invoiceMappers'
import {
  CUSTOMER_REQUIRED, emptyInvoiceLine, LINE_FORM_FIELDS, NOTES_MAX, saleLinesField, type InvoiceLineFormValues,
} from '@/schemas/invoices'
import { INCOME_TYPES, type IncomeType } from '@/types/invoices'
import { PAYMENT_CONDITIONS, type PaymentCondition } from '@/types/documents'
import { PAST_DATE } from '@/services/quotes/quoteForm'
import { DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { optionalText } from '@/shared/forms/fieldSchemas'
import { isIsoDate, todayIso } from '@/shared/lib/businessDate'
import { translator } from '@/shared/i18n'
import { FREQUENCIES, type CreateRecurringRequest, type RecurringFrequency, type RecurringDetail } from '@/types/recurringInvoices'

const t = translator('recurring')

export const MAX_CREDIT_DAYS = 365
export const CREDIT_DAYS = t('creditDaysInvalid', { max: MAX_CREDIT_DAYS })
export const END_BEFORE_NEXT = t('endBeforeNext')

export type RecurringFormValues = {
  customerId: string
  frequency: RecurringFrequency
  nextDate: string
  endDate: string
  paymentCondition: PaymentCondition
  creditDays: string
  notes: string
  incomeType: IncomeType
  lines: InvoiceLineFormValues[]
}

/** Contract rules, shared by the form and the mock. */
export const recurringSchema = (quantityDecimals: number) => z.object({
  customerId: z.string().min(1, CUSTOMER_REQUIRED),
  frequency: z.enum(FREQUENCIES),
  nextDate: z.string().refine(isIsoDate, DATE_MESSAGE).refine((value) => !isIsoDate(value) || value >= todayIso(), PAST_DATE),
  endDate: z.string().refine((value) => value === '' || isIsoDate(value), DATE_MESSAGE),
  paymentCondition: z.enum(PAYMENT_CONDITIONS),
  creditDays: z.string().trim(),
  notes: optionalText(NOTES_MAX),
  incomeType: z.enum(INCOME_TYPES),
  lines: saleLinesField(quantityDecimals),
}).superRefine((values, context) => {
  if (isIsoDate(values.endDate) && isIsoDate(values.nextDate) && values.endDate < values.nextDate) {
    context.addIssue({ code: 'custom', path: ['endDate'], message: END_BEFORE_NEXT })
  }
  const days = Number(values.creditDays)
  if (values.paymentCondition === 'CREDIT' && !(/^\d+$/.test(values.creditDays) && days >= 1 && days <= MAX_CREDIT_DAYS)) {
    context.addIssue({ code: 'custom', path: ['creditDays'], message: CREDIT_DAYS })
  }
})
export type RecurringFormOutput = z.output<ReturnType<typeof recurringSchema>>

export const RECURRING_FORM_FIELDS = [
  'customerId', 'frequency', 'nextDate', 'endDate', 'paymentCondition', 'creditDays', 'notes', 'incomeType', ...LINE_FORM_FIELDS,
] as Path<RecurringFormValues>[]

/** When editing a finished one, or a paused one with a past date, the next invoice is left to be chosen. */
export function toRecurringFormValues(recurring: RecurringDetail | undefined, itbisRate: string, creditTermDays: number): RecurringFormValues {
  if (!recurring) {
    return {
      customerId: '', frequency: 'MONTHLY', nextDate: todayIso(), endDate: '', paymentCondition: 'CREDIT', creditDays: String(creditTermDays),
      notes: '', incomeType: 'OPERATIONS', lines: [emptyInvoiceLine(itbisRate)],
    }
  }
  const { nextDate, creditDays } = recurring
  return {
    customerId: recurring.customerId, frequency: recurring.frequency, nextDate: nextDate && nextDate >= todayIso() ? nextDate : '',
    endDate: recurring.endDate ?? '', paymentCondition: creditDays > 0 ? 'CREDIT' : 'CASH', creditDays: String(creditDays || creditTermDays),
    notes: recurring.notes ?? '', incomeType: recurring.incomeType, lines: recurring.lines.map(toLineFormValues),
  }
}

export const toRecurringRequest = (values: RecurringFormOutput): CreateRecurringRequest => ({
  customerId: values.customerId, frequency: values.frequency, nextDate: values.nextDate,
  ...(values.endDate ? { endDate: values.endDate } : {}),
  creditDays: values.paymentCondition === 'CREDIT' ? Number(values.creditDays) : 0,
  ...(values.notes ? { notes: values.notes } : {}),
  incomeType: values.incomeType,
  lines: values.lines.map(toLineInput),
})
