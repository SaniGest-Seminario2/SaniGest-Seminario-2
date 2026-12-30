import type { InvoiceLine, InvoiceLineInput } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import type { Amounts } from '@/shared/lib/decimal'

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

export type QuoteDetail = {
  id: string
  companyId: number
  /** Prefix from the settings plus a sequence number: `COT-000001`. */
  number: string
  status: QuoteStatus
  customerId: string
  customerName: string
  customerTaxId: string | null
  /** Day it was last saved: that of its prices. */
  issueDate: string
  validUntil: string
  notes: string | null
  lines: InvoiceLine[]
  totals: Amounts
  /** Invoice it became. */
  invoice: { id: string; number: string } | null
  version: number
  createdAt: string
  updatedAt: string
}

export type QuoteSummary = Pick<QuoteDetail, 'id' | 'number' | 'status' | 'customerName' | 'issueDate' | 'validUntil'> & { total: string }
export type QuotesPage = { items: QuoteSummary[]; page: number; size: number; totalElements: number; totalPages: number }
export type QuoteListParams = { companyId: number; page?: number; size?: number; search?: string; status?: QuoteStatus }

export const QUOTES_PATH = '/invoices/quotes'
export const quotePath = (id: string) => `${QUOTES_PATH}/${id}`

/** An expired one is edited to extend its validity. */
export const isEditable = (q: Pick<QuoteDetail, 'status'>) => q.status === 'OPEN' || q.status === 'EXPIRED'
