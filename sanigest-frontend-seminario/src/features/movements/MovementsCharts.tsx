import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Panel } from '@/shared/ui'
import { barWidths } from './model/format'
import type { MovementsSummary } from './model/types'
import styles from './Movements.module.css'

export const FLOW_TITLE = 'Flujo de efectivo por fecha'
export const EXPENSES_TITLE = 'Distribución de egresos'
export const FILTERED_NOTE = 'Con los filtros del listado aplicados.'
export const NO_CHART_DATA = 'Sin datos para el período.'

type Bar = { label: string; amount: string; tone: 'income' | 'expense' }

/** Panel de barras de la maqueta. Sale del `summary` (todo el filtro), nunca de las filas de la página. Los
 * filtros están en el listado: si hay alguno, se avisa. */
export function MovementsCharts({ summary, filtered }: { summary: MovementsSummary; filtered: boolean }) {
  return (
    <Panel as="article" className={styles.charts}>
      <h2>{FLOW_TITLE}</h2>
      <p>Entradas y salidas, sin transferencias internas.{filtered && ` ${FILTERED_NOTE}`}</p>
      <Bars label={FLOW_TITLE} bars={summary.byDay.flatMap(({ day, income, expense }): Bar[] => [
        { label: `${formatBusinessDate(day)} · Ingreso`, amount: income, tone: 'income' },
        { label: `${formatBusinessDate(day)} · Egreso`, amount: expense, tone: 'expense' },
      ])} />
      <h2>{EXPENSES_TITLE}</h2>
      <Bars label={EXPENSES_TITLE}
        bars={summary.expensesByCategory.map(({ category, total }): Bar => ({ label: category, amount: total, tone: 'expense' }))} />
    </Panel>
  )
}

/** El dato está en el texto; la barra es decorativa. */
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
