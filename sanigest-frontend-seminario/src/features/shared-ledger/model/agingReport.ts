import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { AGING_SUMMARY_FIELD } from './aging'
import { AGING_BUCKETS, AGING_LABELS, type AgingTotals } from './types'

const t = translator('ledger')
const doc = translator('documents')

/** What a customer owes, or what is owed to a supplier, by days overdue. */
export type AgingRow = AgingTotals & { id: string; name: string }

/** Aging of balances: one row per customer or supplier with a balance. `summary` covers all of them, not only the page. */
export type AgingReport = Page<AgingRow> & {
  summary: AgingTotals
  /** "Today" the server calculated the days overdue with (`YYYY-MM-DD`). */
  asOf: string
}

export type AgingReportParams = { companyId: number; page?: number; size?: number }

/** `party`: header of the first column ("Cliente" or "Proveedor"). */
export const agingCsv = (party: string, rows: readonly AgingRow[]): string => csvContent(
  [party, ...AGING_BUCKETS.map((b) => AGING_LABELS[b]), t('overdueTotal'), doc('balanceDue')],
  rows.map((r) => [
    escapeCsv(r.name), ...AGING_BUCKETS.map((b) => csvAmount(r[AGING_SUMMARY_FIELD[b]])), csvAmount(r.overdue), csvAmount(r.outstanding),
  ]),
)
