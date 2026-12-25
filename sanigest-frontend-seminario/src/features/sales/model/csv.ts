import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { ANNULLED_LABEL } from '@/features/invoices/model/types'
import { collectPages, csvAmount, csvContent, escapeCsv, tooManyRowsMessage, type CollectResult } from '@/shared/lib/csv'
import type { Sale, SalesPage } from './types'
import { PAYMENT_CONDITION_LABELS, PAYMENT_STATUS_LABELS } from './types'

/** Exportación CSV de ventas. El formato, el límite y la descarga son los comunes de `shared/lib/csv.ts`. */

export { BOM, CSV_MAX_ROWS, CSV_PAGE_SIZE, downloadCsv, escapeCsv } from '@/shared/lib/csv'

export const tooManyRows = (total: number) => tooManyRowsMessage(total, 'ventas')

export const CSV_HEADERS = [
  'Factura', 'NCF', 'Cliente', 'Fecha', 'Condición', 'Total', 'Acreditado', 'Cobrado', 'Saldo', 'Estado de pago',
] as const

export const salesCsv = (rows: readonly Sale[]): string => csvContent(CSV_HEADERS, rows.map((s) => [
  escapeCsv(s.number), escapeCsv(s.ncf), escapeCsv(s.customerName), escapeCsv(s.issueDate),
  escapeCsv(PAYMENT_CONDITION_LABELS[s.paymentCondition]), csvAmount(s.total), csvAmount(s.credited), csvAmount(s.collected),
  csvAmount(s.balance), escapeCsv(isAnnulled(s) ? ANNULLED_LABEL : PAYMENT_STATUS_LABELS[s.paymentStatus]),
]))

/** Todas las páginas del filtro. Exportar en el servidor queda como ticket (ver ../api/contract.md). */
export const collectSales = (fetchPage: (page: number) => Promise<SalesPage>): Promise<CollectResult<Sale>> => collectPages(fetchPage)
