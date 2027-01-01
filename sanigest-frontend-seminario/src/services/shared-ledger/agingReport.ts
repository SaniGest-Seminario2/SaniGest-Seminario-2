import type { Schemas } from '@/types/api'
import { translator } from '@/shared/i18n'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { AGING_SUMMARY_FIELD } from './aging'
import { AGING_BUCKETS, AGING_LABELS, type AgingTotals } from '@/types/sharedLedger'

const t = translator('ledger')
const doc = translator('documents')

/** What a customer owes, or what is owed to a supplier, by days overdue. */
export type AgingRow = AgingTotals & { id: string; name: string }

/** Aging of balances: one row per customer or supplier with a balance. `summary` covers all of them, not only the page. */
export type AgingReport = Omit<Schemas['AgingPageBody.CustomerAgingBody'], 'items'> & { items: AgingRow[] }

export type AgingReportParams = { companyId: number; page?: number; size?: number }

/** `party`: header of the first column ("Cliente" or "Proveedor"). */
export const agingCsv = (party: string, rows: readonly AgingRow[]): string => csvContent(
  [party, ...AGING_BUCKETS.map((right) => AGING_LABELS[right]), t('overdueTotal'), doc('balanceDue')],
  rows.map((row) => [
    escapeCsv(row.name), ...AGING_BUCKETS.map((right) => csvAmount(row[AGING_SUMMARY_FIELD[right]])), csvAmount(row.overdue), csvAmount(row.outstanding),
  ]),
)
