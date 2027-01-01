import { isAnnulled } from '@/services/invoices/creditNotes'
import { ANNULLED_LABEL } from '@/types/documents'
import { translator } from '@/shared/i18n'
import { collectPages, csvAmount, csvContent, escapeCsv, tooManyRowsMessage, type CollectResult } from '@/shared/lib/csv'
import { type Sale, type SalesPage, PAYMENT_CONDITION_LABELS, PAYMENT_STATUS_LABELS } from '@/types/sales'
const t = translator('sales')
const doc = translator('documents')

/** CSV export of sales. The format, the limit and the download are the common ones of `shared/lib/csv.ts`. */

export { BOM, CSV_MAX_ROWS, CSV_PAGE_SIZE, downloadCsv, escapeCsv } from '@/shared/lib/csv'

export const tooManyRows = (total: number) => tooManyRowsMessage(total, t('exportNoun'))

export const CSV_HEADERS = [
  doc('invoice'), 'NCF', doc('customer'), doc('date'), doc('condition'), doc('total'), doc('credited'), doc('collected'), t('balance'), doc('paymentStatus'),
] as const

export const salesCsv = (rows: readonly Sale[]): string => csvContent(CSV_HEADERS, rows.map((sale) => [
  escapeCsv(sale.number), escapeCsv(sale.ncf), escapeCsv(sale.customerName), escapeCsv(sale.issueDate),
  escapeCsv(PAYMENT_CONDITION_LABELS[sale.paymentCondition]), csvAmount(sale.total), csvAmount(sale.credited), csvAmount(sale.collected),
  csvAmount(sale.balance), escapeCsv(isAnnulled(sale) ? ANNULLED_LABEL : PAYMENT_STATUS_LABELS[sale.paymentStatus]),
]))

/** All the pages of the filter. Exporting on the server is left as a ticket (see src/apis/sales/contract.md). */
export const collectSales = (fetchPage: (page: number) => Promise<SalesPage>): Promise<CollectResult<Sale>> => collectPages(fetchPage)
