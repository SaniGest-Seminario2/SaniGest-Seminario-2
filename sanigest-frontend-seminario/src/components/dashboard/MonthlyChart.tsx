import { useState } from 'react'
import { locale, translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { buildBarPath } from './chartParts'
import { useWidth } from '@/hooks/dashboard/useWidth'
import { MONTHLY_SERIES, monthLabel } from './chartSeries'
import { niceMax } from '@/services/dashboard/salesByPeriod'
import type { MonthBalance } from '@/services/dashboard/months'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const HEIGHT = 260
const PAD = { top: 12, right: 12, bottom: 28, left: 56 }
const MAX_BAR = 24
const GAP = 2
const compact = new Intl.NumberFormat(locale, { notation: 'compact', maximumFractionDigits: 1 })

/**
 * Two columns per month: sales and purchases + expenses. Tooltip with the breakdown on hover or with the keyboard
 * (Tab and arrows). The card offers the equivalent table.
 */
export function MonthlyChart({ months }: { months: readonly MonthBalance[] }) {
  const [ref, width] = useWidth<HTMLDivElement>(720)
  const [active, setActive] = useState<number | null>(null)
  const plotW = width - PAD.left - PAD.right
  const plotH = HEIGHT - PAD.top - PAD.bottom
  const top = niceMax(Math.max(0, ...months.flatMap((month) => [Number(month.sales), Number(month.costs)])))
  const slot = plotW / months.length
  const barW = Math.min(MAX_BAR, slot * 0.35)
  const toY = (value: number) => PAD.top + plotH - (value / top) * plotH
  const current = active === null ? undefined : months[active]

  const onKey = (event: React.KeyboardEvent) => {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return
    event.preventDefault()
    setActive(Math.min(months.length - 1, Math.max(0, (active ?? -1) + (event.key === 'ArrowRight' ? 1 : -1))))
  }

  return (
    <div ref={ref} className={styles.chart} onMouseLeave={() => setActive(null)}>
      <svg width={width} height={HEIGHT} viewBox={`0 0 ${width} ${HEIGHT}`} role="img" aria-label={t('monthlyAria')}
        tabIndex={0} onKeyDown={onKey} onFocus={() => setActive((left) => left ?? months.length - 1)} onBlur={() => setActive(null)}>
        <g className={styles.gridLines}>
          {[0, 0.25, 0.5, 0.75, 1].map((tender) => (
            <g key={tender}>
              <line x1={PAD.left} x2={width - PAD.right} y1={toY(tender * top)} y2={toY(tender * top)} className={tender === 0 ? styles.baseline : undefined} />
              <text className={styles.axis} x={PAD.left - 8} y={toY(tender * top) + 4} textAnchor="end">{compact.format(tender * top)}</text>
            </g>
          ))}
        </g>
        {months.map((month, i) => {
          const x = PAD.left + i * slot
          return (
            <g key={month.key} onMouseEnter={() => setActive(i)}>
              {active === i && <rect className={styles.hover} x={x} y={PAD.top} width={slot} height={plotH} rx={4} />}
              {MONTHLY_SERIES.map((series, index) => {
                const value = Number(month[series.key])
                const left = x + slot / 2 + (index === 0 ? -barW - GAP / 2 : GAP / 2)
                return value > 0 && <path key={series.key} className={series.className} d={buildBarPath(left, toY(value), barW, (value / top) * plotH, true)} />
              })}
              <text className={styles.axis} x={x + slot / 2} y={HEIGHT - 8} textAnchor="middle">{monthLabel(month.from)}</text>
              <rect className={styles.hit} x={x} y={PAD.top} width={slot} height={plotH + PAD.bottom} />
            </g>
          )
        })}
      </svg>
      {current && active !== null && (
        <div className={styles.tooltip} role="tooltip"
          style={{
            left: Math.min(width - 120, Math.max(120, PAD.left + (active + 0.5) * slot)),
            top: Math.max(130, toY(Math.max(Number(current.sales), Number(current.costs)))),
          }}>
          <strong>{monthLabel(current.from)}</strong>
          <dl>
            <dt><i className={MONTHLY_SERIES[0].swatch} />{t('sales')}</dt><dd>{formatMoney(current.sales)}</dd>
            <dt><i className={MONTHLY_SERIES[1].swatch} />{t('costs')}</dt><dd>{formatMoney(current.costs)}</dd>
            <dt>{t('goods')}</dt><dd>{formatMoney(current.merchandise)}</dd>
            <dt>{t('expenses')}</dt><dd>{formatMoney(current.expenses)}</dd>
            <dt>{t('difference')}</dt><dd><b>{formatMoney(current.difference)}</b></dd>
          </dl>
        </div>
      )}
    </div>
  )
}
