import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { AGING_SUMMARY_FIELD, hasBalance } from '@/services/shared-ledger/aging'
import { AGING_LABELS, type AgingBucket, type AgingTotals } from '@/types/sharedLedger'
import styles from './Ledger.module.css'

const t = translator('ledger')
const doc = translator('documents')

const PENDING = <span className={styles.pending}>—</span>
const money = (value: string | undefined) => value && formatMoney(value)

type Props = {
  summary: AgingTotals | undefined
  /** Last indicator: "Cobrado en el período" or "Pagado en el período". */
  paidLabel: string
  paidInRange: string | undefined
  aging: AgingBucket | undefined
  onAging: (bucket: AgingBucket) => void
}

/**
 * Indicators of **all** the accounts in the filter (not only the page). The aging buckets are buttons: they apply
 * that filter (and remove it if it was already there).
 */
export function AgingIndicators({ summary, paidLabel, paidInRange, aging, onAging }: Props) {
  const overdue = summary && hasBalance(summary.overdue)
  const tramo = (bucket: AgingBucket, label = AGING_LABELS[bucket]) => (
    <button key={bucket} type="button" aria-pressed={aging === bucket} onClick={() => onAging(bucket)}>
      <small>{label}</small>
      <strong>{money(summary?.[AGING_SUMMARY_FIELD[bucket]]) ?? PENDING}</strong>
    </button>
  )
  return (
    <div className={styles.summary} role="group" aria-label={t('indicators')}>
      <div><small>{doc('balanceDue')}</small><strong>{money(summary?.outstanding) ?? PENDING}</strong></div>
      <div><small>{t('overdueTotal')}</small><strong className={overdue ? styles.danger : undefined}>{money(summary?.overdue) ?? PENDING}</strong></div>
      {tramo('CURRENT')}
      {tramo('D1_30')}
      {tramo('D31_60')}
      {tramo('D61_90')}
      {tramo('D90_PLUS')}
      <div><small>{paidLabel}</small><strong>{money(paidInRange) ?? PENDING}</strong></div>
    </div>
  )
}
