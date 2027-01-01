import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Panel } from '@/components/ui'
import { barWidths } from '@/services/movements/format'
import { categoryLabel } from '@/services/movements/labels'
import type { MovementsSummary } from '@/types/movements'
import styles from './Movements.module.css'
import { FLOW_TITLE, EXPENSES_TITLE, FILTERED_NOTE, NO_CHART_DATA } from '@/constants/movements'

const t = translator('movements')

type Bar = { label: string; amount: string; tone: 'income' | 'expense' }

/** The mockup's bar panel. It comes from the `summary` (the whole filter), never from the page's rows. The
 * filters are in the list: if there are any, it is reported. */
export function MovementsCharts({ summary, filtered }: { summary: MovementsSummary; filtered: boolean }) {
  return (
    <Panel as="article" className={styles.charts}>
      <h2>{FLOW_TITLE}</h2>
      <p>{t('flowText')}{filtered && ` ${FILTERED_NOTE}`}</p>
      <Bars label={FLOW_TITLE} bars={summary.byDay.flatMap(({ day, income, expense }): Bar[] => [
        { label: t('incomeOn', { date: formatBusinessDate(day) }), amount: income, tone: 'income' },
        { label: t('expenseOn', { date: formatBusinessDate(day) }), amount: expense, tone: 'expense' },
      ])} />
      <h2>{EXPENSES_TITLE}</h2>
      <Bars label={EXPENSES_TITLE}
        bars={summary.expensesByCategory.map(({ category, total }): Bar => ({ label: categoryLabel(category), amount: total, tone: 'expense' }))} />
    </Panel>
  )
}

/** The data is in the text; the bar is decorative. */
function Bars({ label, bars }: { label: string; bars: readonly Bar[] }) {
  if (bars.length === 0) return <div className={styles.bar}>{NO_CHART_DATA}</div>
  const widths = barWidths(bars.map((b) => b.amount))
  return (
    <div role="group" aria-label={label}>
      {bars.map((b, i) => (
        <div key={b.label} className={styles.bar}>
          <span>{b.label}: {formatMoney(b.amount)}</span>
          <div className={styles.track} aria-hidden="true">
            <div className={styles[b.tone]} data-tone={b.tone} style={{ width: `${widths[i]}%` }} />
          </div>
        </div>
      ))}
    </div>
  )
}
