import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { AGING_SUMMARY_FIELD } from './aging'
import { AGING_BUCKETS, AGING_LABELS, type AgingTotals } from './types'

const t = translator('ledger')
const doc = translator('documents')

/** Lo que debe un cliente, o lo que se debe a un proveedor, por días de atraso. */
export type AgingRow = AgingTotals & { id: string; name: string }

/** Antigüedad de saldos: una fila por cliente o proveedor con saldo. `summary` es de todos, no solo de la página. */
export type AgingReport = Page<AgingRow> & {
  summary: AgingTotals
  /** "Hoy" con el que el servidor calculó el atraso (`AAAA-MM-DD`). */
  asOf: string
}

export type AgingReportParams = { companyId: number; page?: number; size?: number }

/** `party`: encabezado de la primera columna ("Cliente" o "Proveedor"). */
export const agingCsv = (party: string, rows: readonly AgingRow[]): string => csvContent(
  [party, ...AGING_BUCKETS.map((b) => AGING_LABELS[b]), t('overdueTotal'), doc('balanceDue')],
  rows.map((r) => [
    escapeCsv(r.name), ...AGING_BUCKETS.map((b) => csvAmount(r[AGING_SUMMARY_FIELD[b]])), csvAmount(r.overdue), csvAmount(r.outstanding),
  ]),
)
