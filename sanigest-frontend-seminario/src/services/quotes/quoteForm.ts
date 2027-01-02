import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { toLineFormValues, toLineInput } from '@/services/invoices/invoiceMappers'
import {
  CUSTOMER_REQUIRED, emptyInvoiceLine, LINE_FORM_FIELDS, NOTES_MAX, saleLinesField, type InvoiceLineFormValues,
} from '@/schemas/invoices'
import { DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { optionalText } from '@/shared/forms/fieldSchemas'
import { isIsoDate, addDays, todayIso } from '@/shared/lib/businessDate'
import { translator } from '@/shared/i18n'
import type { CreateQuoteRequest, QuoteDetail } from '@/types/quotes'

const doc = translator('documents')

export const DEFAULT_VALIDITY_DAYS = 15
export const PAST_DATE = doc('pastDate')

export type QuoteFormValues = { customerId: string; validUntil: string; notes: string; lines: InvoiceLineFormValues[] }

/** Contract rules, shared by the form and the mock. */
export const quoteSchema = (quantityDecimals: number) => z.object({
  customerId: z.string().min(1, CUSTOMER_REQUIRED),
  validUntil: z.string().refine(isIsoDate, DATE_MESSAGE).refine((value) => !isIsoDate(value) || value >= todayIso(), PAST_DATE),
  notes: optionalText(NOTES_MAX),
  lines: saleLinesField(quantityDecimals),
})
export type QuoteFormOutput = z.output<ReturnType<typeof quoteSchema>>

export const QUOTE_FORM_FIELDS = ['customerId', 'validUntil', 'notes', ...LINE_FORM_FIELDS] as Path<QuoteFormValues>[]

/** When editing an expired one another validity is proposed; the rest keeps what was stored. */
export function toQuoteFormValues(quote: QuoteDetail | undefined, itbisRate: string): QuoteFormValues {
  const proposed = addDays(todayIso(), DEFAULT_VALIDITY_DAYS)
  if (!quote) return { customerId: '', validUntil: proposed, notes: '', lines: [emptyInvoiceLine(itbisRate)] }
  return {
    customerId: quote.customerId, validUntil: quote.status === 'EXPIRED' ? proposed : quote.validUntil, notes: quote.notes ?? '',
    lines: quote.lines.map(toLineFormValues),
  }
}

export const toQuoteRequest = (values: QuoteFormOutput): CreateQuoteRequest => ({
  customerId: values.customerId, validUntil: values.validUntil, ...(values.notes ? { notes: values.notes } : {}),
  lines: values.lines.map(toLineInput),
})
