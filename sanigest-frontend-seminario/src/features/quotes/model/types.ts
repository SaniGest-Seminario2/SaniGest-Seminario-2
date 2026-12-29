import type { InvoiceLine, InvoiceLineInput } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import type { Amounts } from '@/shared/lib/decimal'

const t = translator('quotes')

/** Contrato de cotizaciones (docs/quote-api.md del backend). */

/** `EXPIRED`: abierta cuya validez terminó. */
export const QUOTE_STATUSES = ['OPEN', 'EXPIRED', 'REJECTED', 'INVOICED'] as const
export type QuoteStatus = (typeof QUOTE_STATUSES)[number]
export const QUOTE_STATUS_LABELS: Readonly<Record<QuoteStatus, string>> = {
  OPEN: t('status_OPEN'), EXPIRED: t('status_EXPIRED'), REJECTED: t('status_REJECTED'), INVOICED: t('status_INVOICED'),
}

export type CreateQuoteRequest = {
  customerId: string
  /** Último día de validez, `AAAA-MM-DD`: hoy o después. */
  validUntil: string
  notes?: string
  lines: InvoiceLineInput[]
}
export type UpdateQuoteRequest = CreateQuoteRequest & { version: number }

export type QuoteDetail = {
  id: string
  companyId: number
  /** Prefijo de la configuración más un correlativo: `COT-000001`. */
  number: string
  status: QuoteStatus
  customerId: string
  customerName: string
  customerTaxId: string | null
  /** Día en que se guardó por última vez: el de sus precios. */
  issueDate: string
  validUntil: string
  notes: string | null
  lines: InvoiceLine[]
  totals: Amounts
  /** Factura en que se convirtió. */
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

/** Una vencida se edita para ampliar su validez. */
export const isEditable = (q: Pick<QuoteDetail, 'status'>) => q.status === 'OPEN' || q.status === 'EXPIRED'
