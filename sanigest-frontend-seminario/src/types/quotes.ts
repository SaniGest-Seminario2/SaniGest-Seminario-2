import type { InvoiceLineInput } from './invoices'
import type { Schemas } from './api'
import { translator } from '@/shared/i18n'

const t = translator('quotes')

/** Quotes contract (the backend's docs/quote-api.md). */

/** `EXPIRED`: open one whose validity ended. */
export const QUOTE_STATUSES = ['OPEN', 'EXPIRED', 'REJECTED', 'INVOICED'] as const
export type QuoteStatus = (typeof QUOTE_STATUSES)[number]
export const QUOTE_STATUS_LABELS: Readonly<Record<QuoteStatus, string>> = {
  OPEN: t('status_OPEN'), EXPIRED: t('status_EXPIRED'), REJECTED: t('status_REJECTED'), INVOICED: t('status_INVOICED'),
}

export type CreateQuoteRequest = {
  customerId: string
  /** Last day of validity, `YYYY-MM-DD`: today or later. */
  validUntil: string
  notes?: string
  lines: InvoiceLineInput[]
}
export type UpdateQuoteRequest = CreateQuoteRequest & { version: number }

export type QuoteDetail = Schemas['QuoteBody']

export type QuoteSummary = Schemas['QuotePageBody.Item']
export type QuotesPage = Schemas['QuotePageBody']
export type QuoteListParams = { companyId: number; page?: number; size?: number; search?: string; status?: QuoteStatus }

/** An expired one is edited to extend its validity. */
export const isEditable = (searchText: Pick<QuoteDetail, 'status'>) => searchText.status === 'OPEN' || searchText.status === 'EXPIRED'
