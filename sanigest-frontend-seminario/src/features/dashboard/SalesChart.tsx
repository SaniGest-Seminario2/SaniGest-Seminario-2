import { useEffect, useRef, useState } from 'react'
import { formatMoney } from '@/shared/lib/money'
import { bucketLabel, bucketTitle, SERIES } from './chartSeries'
import { niceMax, type Bucket, type Granularity } from './model/days'
import styles from './Dashboard.module.css'

const H = 260
const PAD = { top: 12, right: 12, bottom: 28, left: 56 }
const MAX_BAR = 24
const RADIUS = 4
const GAP = 2
const count = new Intl.NumberFormat('es-DO')
const compact = new Intl.NumberFormat('es-DO', { notation: 'compact', maximumFractionDigits: 1 })

/** Segmento: solo el de arriba lleva el extremo redondeado; la base siempre es recta. */
function segment(x: number, y: number, w: number, h: number, rounded: boolean): string {
  const r = rounded ? Math.min(RADIUS, w / 2, h) : 0
  return `M${x},${y + h}V${y + r}Q${x},${y} ${x + r},${y}H${x + w - r}Q${x + w},${y} ${x + w},${y + r}V${y + h}Z`
}

function useWidth<T extends HTMLElement>(fallback: number) {
  const ref = useRef<T>(null)
  const [width, setWidth] = useState(fallback)
  useEffect(() => {
    const el = ref.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(280, Math.round(entry.contentRect.width))))
    observer.observe(el)
    return () => observer.disconnect()
  }, [])
  return [ref, width] as const
}

/**
 * Ventas por período: columnas apiladas contado + crédito (2 series: leyenda arriba), con 2px de separación entre
 * segmentos. Tooltip al pasar el mouse o con el teclado (Tab y flechas). La tabla equivalente la ofrece la página.
 */
export function SalesChart({ buckets, granularity }: { buckets: readonly Bucket[]; granularity: Granularity }) {
  const [ref, W] = useWidth<HTMLDivElement>(720)
  const [active, setActive] = useState<number | null>(null)
  const plotW = W - PAD.left - PAD.right
  const plotH = H - PAD.top - PAD.bottom
  const top = niceMax(Math.max(0, ...buckets.map((b) => Number(b.total))))
  const slot = plotW / Math.max(buckets.length, 1)
  const barW = Math.max(3, Math.min(MAX_BAR, slot * 0.7))
  const yOf = (v: number) => PAD.top + plotH - (v / top) * plotH
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => t * top)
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
      <svg width={W} height={H} viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Ventas por período, contado y crédito"
        tabIndex={0} onKeyDown={onKey} onFocus={() => setActive((a) => a ?? buckets.length - 1)} onBlur={() => setActive(null)}>
        <g className={styles.gridLines}>
          {ticks.map((t) => (
            <g key={t}>
              <line x1={PAD.left} x2={W - PAD.right} y1={yOf(t)} y2={yOf(t)} className={t === 0 ? styles.baseline : undefined} />
              <text className={styles.axis} x={PAD.left - 8} y={yOf(t) + 4} textAnchor="end">{compact.format(t)}</text>
            </g>
          ))}
        </g>
        {buckets.map((b, i) => {
          const x = PAD.left + i * slot
          const bx = x + (slot - barW) / 2
          const cash = Number(b.cash)
          const credit = Number(b.credit)
          const hCash = (cash / top) * plotH
          const hCredit = (credit / top) * plotH
          const gap = hCash > 0 && hCredit > 0 ? GAP : 0
          return (
            <g key={b.key} onMouseEnter={() => setActive(i)}>
              {active === i && <rect className={styles.hover} x={x} y={PAD.top} width={slot} height={plotH} rx={4} />}
              {hCash > 0 && <path className={SERIES[0].className} d={segment(bx, yOf(cash), barW, hCash, hCredit === 0)} />}
              {hCredit > 0 && (
                <path className={SERIES[1].className}
                  d={segment(bx, yOf(cash + credit), barW, Math.max(0.5, hCredit - gap), true)} />
              )}
              {i % labelEvery === 0 && (
                <text className={styles.axis} x={x + slot / 2} y={H - 8} textAnchor="middle">{bucketLabel(b, granularity)}</text>
              )}
              <rect className={styles.hit} x={x} y={PAD.top} width={slot} height={plotH + PAD.bottom} />
            </g>
          )
        })}
      </svg>
      {current && active !== null && (
        <div className={styles.tooltip} role="tooltip"
          style={{
            left: Math.min(W - 90, Math.max(90, PAD.left + (active + 0.5) * slot)),
            top: Math.max(56, yOf(Number(current.total))),
          }}>
          <strong>{bucketTitle(current, granularity)}</strong>
          <dl>
            <dt><i className={SERIES[0].swatch} />Contado</dt><dd>{formatMoney(current.cash)}</dd>
            <dt><i className={SERIES[1].swatch} />Crédito</dt><dd>{formatMoney(current.credit)}</dd>
            <dt>Total</dt><dd><b>{formatMoney(current.total)}</b></dd>
            <dt>Ventas</dt><dd>{count.format(current.count)}</dd>
          </dl>
        </div>
      )}
    </div>
  )
}
