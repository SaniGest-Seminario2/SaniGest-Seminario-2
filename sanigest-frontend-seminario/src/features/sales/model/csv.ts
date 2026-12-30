import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { ANNULLED_LABEL } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import { collectPages, csvAmount, csvContent, escapeCsv, tooManyRowsMessage, type CollectResult } from '@/shared/lib/csv'
import type { Sale, SalesPage } from './types'
import { PAYMENT_CONDITION_LABELS, PAYMENT_STATUS_LABELS } from './types'

const t = translator('sales')
const doc = translator('documents')

/** CSV export of sales. The format, the limit and the download are the common ones of `shared/lib/csv.ts`. */

export { BOM, CSV_MAX_ROWS, CSV_PAGE_SIZE, downloadCsv, escapeCsv } from '@/shared/lib/csv'

export const tooManyRows = (total: number) => tooManyRowsMessage(total, t('exportNoun'))

export const CSV_HEADERS = [
  doc('invoice'), 'NCF', doc('customer'), doc('date'), doc('condition'), doc('total'), doc('credited'), doc('collected'), t('balance'), doc('paymentStatus'),
] as const

export const salesCsv = (rows: readonly Sale[]): string => csvContent(CSV_HEADERS, rows.map((s) => [
  escapeCsv(s.number), escapeCsv(s.ncf), escapeCsv(s.customerName), escapeCsv(s.issueDate),
  escapeCsv(PAYMENT_CONDITION_LABELS[s.paymentCondition]), csvAmount(s.total), csvAmount(s.credited), csvAmount(s.collected),
  csvAmount(s.balance), escapeCsv(isAnnulled(s) ? ANNULLED_LABEL : PAYMENT_STATUS_LABELS[s.paymentStatus]),
]))

/** All the pages of the filter. Exporting on the server is left as a ticket (see ../api/contract.md). */
export const collectSales = (fetchPage: (page: number) => Promise<SalesPage>): Promise<CollectResult<Sale>> => collectPages(fetchPage)
