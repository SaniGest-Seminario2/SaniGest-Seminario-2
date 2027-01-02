import { useState } from 'react'
import { locale, translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { buildBarPath } from './chartParts'
import { useWidth } from '@/hooks/dashboard/useWidth'
import { bucketLabel, bucketTitle, SERIES } from './chartSeries'
import { niceMax, type SalesBucket, type ChartGranularity } from '@/services/dashboard/salesByPeriod'
import styles from './Dashboard.module.css'

const t = translator('dashboard')
const doc = translator('documents')

const HEIGHT = 260
const PAD = { top: 12, right: 12, bottom: 28, left: 56 }
const MAX_BAR = 24
const GAP = 2
const count = new Intl.NumberFormat(locale)
const compact = new Intl.NumberFormat(locale, { notation: 'compact', maximumFractionDigits: 1 })

/**
 * Sales by period: stacked cash + credit columns (2 series: legend above), with a 2px gap between segments.
 * Tooltip on hover or with the keyboard (Tab and arrows). The page offers the equivalent table.
 */
export function SalesChart({ buckets, granularity }: { buckets: readonly SalesBucket[]; granularity: ChartGranularity }) {
  const [ref, width] = useWidth<HTMLDivElement>(720)
  const [active, setActive] = useState<number | null>(null)
  const plotW = width - PAD.left - PAD.right
  const plotH = HEIGHT - PAD.top - PAD.bottom
  const top = niceMax(Math.max(0, ...buckets.map((bucket) => Number(bucket.total))))
  const slot = plotW / Math.max(buckets.length, 1)
  const barW = Math.max(3, Math.min(MAX_BAR, slot * 0.7))
  const toY = (value: number) => PAD.top + plotH - (value / top) * plotH
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((tender) => tender * top)
  const labelEvery = Math.max(1, Math.ceil(buckets.length / Math.max(2, Math.floor(plotW / 56))))
  const current = active === null ? null : buckets[active]

  const onKey = (event: React.KeyboardEvent) => {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return
    event.preventDefault()
    const next = Math.min(buckets.length - 1, Math.max(0, (active ?? -1) + (event.key === 'ArrowRight' ? 1 : -1)))
    setActive(next)
  }

  return (
    <div ref={ref} className={styles.chart} onMouseLeave={() => setActive(null)}>
      <svg width={width} height={HEIGHT} viewBox={`0 0 ${width} ${HEIGHT}`} role="img" aria-label={t('salesAria')}
        tabIndex={0} onKeyDown={onKey} onFocus={() => setActive((left) => left ?? buckets.length - 1)} onBlur={() => setActive(null)}>
        <g className={styles.gridLines}>
          {ticks.map((tick) => (
            <g key={tick}>
              <line x1={PAD.left} x2={width - PAD.right} y1={toY(tick)} y2={toY(tick)} className={tick === 0 ? styles.baseline : undefined} />
              <text className={styles.axis} x={PAD.left - 8} y={toY(tick) + 4} textAnchor="end">{compact.format(tick)}</text>
            </g>
          ))}
        </g>
        {buckets.map((bucket, i) => {
          const x = PAD.left + i * slot
          const barX = x + (slot - barW) / 2
          const cash = Number(bucket.cash)
          const credit = Number(bucket.credit)
          const hCash = (cash / top) * plotH
          const hCredit = (credit / top) * plotH
          const gap = hCash > 0 && hCredit > 0 ? GAP : 0
          return (
            <g key={bucket.key} onMouseEnter={() => setActive(i)}>
              {active === i && <rect className={styles.hover} x={x} y={PAD.top} width={slot} height={plotH} rx={4} />}
              {hCash > 0 && <path className={SERIES[0].className} d={buildBarPath(barX, toY(cash), barW, hCash, hCredit === 0)} />}
              {hCredit > 0 && (
                <path className={SERIES[1].className}
                  d={buildBarPath(barX, toY(cash + credit), barW, Math.max(0.5, hCredit - gap), true)} />
              )}
              {i % labelEvery === 0 && (
                <text className={styles.axis} x={x + slot / 2} y={HEIGHT - 8} textAnchor="middle">{bucketLabel(bucket, granularity)}</text>
              )}
              <rect className={styles.hit} x={x} y={PAD.top} width={slot} height={plotH + PAD.bottom} />
            </g>
          )
        })}
      </svg>
      {current && active !== null && (
        <div className={styles.tooltip} role="tooltip"
          style={{
            left: Math.min(width - 90, Math.max(90, PAD.left + (active + 0.5) * slot)),
            top: Math.max(56, toY(Number(current.total))),
          }}>
          <strong>{bucketTitle(current, granularity)}</strong>
          <dl>
            <dt><i className={SERIES[0].swatch} />{t('cash')}</dt><dd>{formatMoney(current.cash)}</dd>
            <dt><i className={SERIES[1].swatch} />{t('credit')}</dt><dd>{formatMoney(current.credit)}</dd>
            <dt>{doc('total')}</dt><dd><b>{formatMoney(current.total)}</b></dd>
            <dt>{t('sales')}</dt><dd>{count.format(current.count)}</dd>
          </dl>
        </div>
      )}
    </div>
  )
}
