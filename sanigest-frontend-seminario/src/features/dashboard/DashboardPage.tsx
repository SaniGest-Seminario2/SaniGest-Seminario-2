import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import { getErrorMessage } from '@/shared/api'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, PageHeader, Panel } from '@/shared/ui'
import { useGetAnalyticsSummaryQuery, useGetDailySalesQuery, useGetTopProductsQuery } from './api/analyticsApi'
import { AlertsCard } from './AlertsCard'
import { Card } from './Card'
import { DashboardGuard } from './DashboardGuard'
import { bucketize, changeOf, granularityOf, GRANULARITY_LABELS } from './model/days'
import {
  DASHBOARD_PERIOD_LABELS, DASHBOARD_PERIODS, dashboardPeriodOf, dashboardRange, DEFAULT_DASHBOARD_PERIOD, MAX_RANGE_DAYS,
  MIN_DATE, previousRange, rangeError, type DashboardPeriod,
} from './model/period'
import type { AnalyticsSummary, PurchaseTotals } from './model/types'
import { bucketTitle, SERIES } from './chartSeries'
import { LowStockCard } from './LowStockCard'
import { MonthlyCard } from './MonthlyCard'
import { ProInsightsCard } from './ProInsightsCard'
import { ProjectionCard } from './ProjectionCard'
import { ReceivablesCard } from './ReceivablesCard'
import { SalesChart } from './SalesChart'
import styles from './Dashboard.module.css'

export const DASHBOARD_TITLE = 'Dashboard'
const count = new Intl.NumberFormat('es-DO')
const quantity = new Intl.NumberFormat('es-DO', { maximumFractionDigits: 2 })
const percent = new Intl.NumberFormat('es-DO', { style: 'percent', maximumFractionDigits: 1, signDisplay: 'exceptZero' })
const TOP_LIMIT = 10
const TOP_COLLAPSED = 5

const PURCHASE_ROWS: readonly { key: keyof Omit<PurchaseTotals, 'count' | 'total'>; label: string }[] = [
  { key: 'purchases', label: 'Mercancía' }, { key: 'expenses', label: 'Gastos' }, { key: 'assets', label: 'Activos' },
]

type Kpi = { label: string; value?: string; change?: number | null; hint?: string; inverse?: boolean }

/** Variación contra el período anterior: flecha + signo + texto, nunca solo color. */
function Change({ value, inverse = false }: { value: number | null | undefined; inverse?: boolean }) {
  if (value === undefined) return null
  if (value === null) return <span className={styles.changeNone}>Sin datos del período anterior</span>
  const good = inverse ? value < 0 : value > 0
  const tone = value === 0 ? styles.changeNone : good ? styles.changeUp : styles.changeDown
  return (
    <span className={tone}>
      <span aria-hidden="true">{value > 0 ? '▲' : value < 0 ? '▼' : '='}</span> {percent.format(value)} vs. período anterior
    </span>
  )
}

function KpiCards({ items }: { items: readonly Kpi[] }) {
  return (
    <div className={styles.kpis}>
      {items.map((k) => (
        <div key={k.label} className={styles.kpi}>
          <small>{k.label}</small>
          <strong>{k.value ?? <span className={styles.skeleton} aria-label="Cargando" />}</strong>
          {k.hint && <span className={styles.changeNone}>{k.hint}</span>}
          <Change value={k.change} inverse={k.inverse} />
        </div>
      ))}
    </div>
  )
}

/** Barras horizontales de una sola serie: nombre y valor en texto, la barra solo da la proporción. */
function HBars({ rows, label }: { rows: readonly { key: string; label: string; sub?: string; value: number; text: string }[]; label: string }) {
  const max = Math.max(0, ...rows.map((r) => r.value))
  return (
    <ol className={styles.hbars} aria-label={label}>
      {rows.map((r) => (
        <li key={r.key}>
          <div className={styles.hbarHead}>
            <span className={styles.hbarName} title={r.label}>{r.label}{r.sub && <small>{r.sub}</small>}</span>
            <span className={styles.value}>{r.text}</span>
          </div>
          <span className={styles.track}>
            {r.value > 0 && <span className={styles.fill} style={{ width: `${(r.value / max) * 100}%` }} />}
          </span>
        </li>
      ))}
    </ol>
  )
}

const kpisOf = (s: AnalyticsSummary | undefined, prev: AnalyticsSummary | undefined): Kpi[] => [
  { label: 'Total vendido', value: s && formatMoney(s.sales.total), change: s && prev ? changeOf(s.sales.total, prev.sales.total) : undefined },
  { label: 'Ventas', value: s && count.format(s.sales.count), change: s && prev ? changeOf(String(s.sales.count), String(prev.sales.count)) : undefined },
  { label: 'Ticket promedio', value: s && formatMoney(s.sales.averageTicket),
    change: s && prev ? changeOf(s.sales.averageTicket, prev.sales.averageTicket) : undefined },
  { label: 'Compras y gastos', value: s && formatMoney(s.purchases.total), inverse: true,
    change: s && prev ? changeOf(s.purchases.total, prev.purchases.total) : undefined },
  { label: 'Resultado neto', value: s && formatMoney(s.net), hint: s ? 'Ventas menos compras y gastos' : undefined },
]

function Dashboard() {
  const companyId = useAppSelector(selectActiveCompanyId) ?? 0
  const { canRead: canReadReceivables } = useReceivablesAccess()
  const { canRead: canReadProducts } = useProductsAccess()
  const canReadInsights = usePermission('INSIGHTS_READ')
  const [params, setParams] = useSearchParams()
  const [showTable, setShowTable] = useState(false)
  const [showAllProducts, setShowAllProducts] = useState(false)
  const now = new Date()
  const param = (name: string) => {
    const value = params.get(name)
    return value && isIsoDate(value) ? value : undefined
  }
  const custom = params.has('from') || params.has('to')
  const fallback = dashboardRange(DEFAULT_DASHBOARD_PERIOD, now)
  const from = custom ? param('from') : fallback.from
  const to = custom ? param('to') : fallback.to
  const error = rangeError(from, to)
  const range = error ? null : { from: from!, to: to! }
  const period = range ? dashboardPeriodOf(range, now) : null
  const skip = !companyId || range === null
  const args = { companyId, from, to }

  const summaryQuery = useGetAnalyticsSummaryQuery(args, { skip })
  const previousQuery = useGetAnalyticsSummaryQuery({ companyId, ...(range ? previousRange(range) : {}) }, { skip })
  const dailyQuery = useGetDailySalesQuery(args, { skip })
  const topQuery = useGetTopProductsQuery({ ...args, limit: TOP_LIMIT }, { skip })
  const summary = summaryQuery.data
  const loadError = summaryQuery.error ?? dailyQuery.error ?? topQuery.error

  const setRange = (next: { from?: string; to?: string }) => setParams((current) => {
    const out = new URLSearchParams(current)
    for (const name of ['from', 'to'] as const) out.set(name, next[name] ?? '')
    return out
  }, { replace: true })
  const choose = (p: DashboardPeriod) => setRange(dashboardRange(p, new Date()))

  const daily = dailyQuery.data
  const granularity = daily ? granularityOf(daily.range.from, daily.range.to) : 'day'
  const buckets = daily ? bucketize(daily.range.from, daily.range.to, daily.days, granularity) : []
  const hasSales = buckets.some((b) => b.count > 0)
  const products = topQuery.data?.products ?? []
  const visibleProducts = showAllProducts ? products : products.slice(0, TOP_COLLAPSED)
  const retry = () => { void summaryQuery.refetch(); void dailyQuery.refetch(); void topQuery.refetch() }

  return (
    <div className={styles.dashboard}>
      <PageHeader title={DASHBOARD_TITLE} description="Resumen de ventas y compras de la empresa." />

      {(canReadReceivables || canReadProducts) && (
        <div className={styles.columns}>
          {canReadReceivables && <ReceivablesCard companyId={companyId} />}
          {canReadProducts && <LowStockCard companyId={companyId} />}
        </div>
      )}
      {canReadInsights
        ? (
          <div className={styles.columns}>
            <AlertsCard companyId={companyId} />
            <ProjectionCard companyId={companyId} />
          </div>
        )
        : <ProInsightsCard />}
      <MonthlyCard companyId={companyId} />

      <h2 className={styles.sectionTitle}>Análisis por período</h2>
      <Panel className={styles.toolbar}>
        <div className={styles.periods} role="group" aria-label="Período">
          {DASHBOARD_PERIODS.map((p) => (
            <button key={p} type="button" className={styles.period} aria-pressed={period === p} onClick={() => choose(p)}>
              {DASHBOARD_PERIOD_LABELS[p]}
            </button>
          ))}
        </div>
        <div className={styles.dates}>
          <label>Desde
            <input type="date" value={from ?? ''} min={MIN_DATE} max={to} aria-invalid={error !== null || undefined}
              onChange={(e) => setRange({ from: e.target.value || undefined, to })} />
          </label>
          <label>Hasta
            <input type="date" value={to ?? ''} min={from ?? MIN_DATE} aria-invalid={error !== null || undefined}
              onChange={(e) => setRange({ from, to: e.target.value || undefined })} />
          </label>
        </div>
        {error
          ? <p className={styles.fieldError} role="alert">{error}</p>
          : <p className={styles.rangeNote}>{formatBusinessDate(range!.from)} – {formatBusinessDate(range!.to)} · máximo {MAX_RANGE_DAYS} días</p>}
      </Panel>

      {loadError !== undefined && !error && (
        <Alert variant="error" title="No se pudo cargar el dashboard">
          <p>{getErrorMessage(loadError)}</p>
          <Button variant="link" onClick={retry}>Reintentar</Button>
        </Alert>
      )}

      {!error && <KpiCards items={kpisOf(summary, previousQuery.data)} />}

      {!error && (
        <Card title={`Ventas ${GRANULARITY_LABELS[granularity]}`}
          subtitle={summary ? `${formatMoney(summary.sales.cash)} de contado · ${formatMoney(summary.sales.credit)} a crédito` : undefined}
          actions={hasSales && (
            <Button variant="secondary" onClick={() => setShowTable((v) => !v)} aria-pressed={showTable}>
              {showTable ? 'Ver gráfico' : 'Ver tabla'}
            </Button>
          )}>
          {dailyQuery.isFetching && !daily && <div className={styles.chartSkeleton} aria-label="Cargando gráfico" />}
          {daily && !hasSales && <p className={styles.empty}>No hay ventas en este período.</p>}
          {daily && hasSales && !showTable && (
            <>
              <ul className={styles.legend} aria-label="Leyenda">
                {SERIES.map((s) => <li key={s.key}><i className={s.swatch} />{s.label}</li>)}
              </ul>
              <SalesChart buckets={buckets} granularity={granularity} />
            </>
          )}
          {daily && hasSales && showTable && (
            <div className={styles.tableWrap}>
              <table className={styles.table}>
                <caption className="visually-hidden">Ventas {GRANULARITY_LABELS[granularity]}</caption>
                <thead><tr><th>Período</th><th>Contado</th><th>Crédito</th><th>Total</th><th>Ventas</th></tr></thead>
                <tbody>
                  {buckets.map((b) => (
                    <tr key={b.key}>
                      <td>{bucketTitle(b, granularity)}</td><td>{formatMoney(b.cash)}</td><td>{formatMoney(b.credit)}</td>
                      <td>{formatMoney(b.total)}</td><td>{count.format(b.count)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      )}

      {!error && (
        <div className={styles.columns}>
          <Card title="Productos más vendidos" subtitle="Por monto vendido, ITBIS incluido"
            actions={products.length > TOP_COLLAPSED && (
              <Button variant="link" onClick={() => setShowAllProducts((v) => !v)}>
                {showAllProducts ? 'Ver menos' : `Ver top ${products.length}`}
              </Button>
            )}>
            {!topQuery.data && <div className={styles.listSkeleton} aria-label="Cargando productos" />}
            {topQuery.data && products.length === 0 && <p className={styles.empty}>No hay ventas en este período.</p>}
            {products.length > 0 && (
              <HBars label="Productos más vendidos" rows={visibleProducts.map((p) => ({
                key: p.productId, label: p.productName,
                sub: `${quantity.format(Number(p.quantity))} ${p.itemType === 'SERVICE' ? 'servicios' : 'unidades'}`,
                value: Number(p.total), text: formatMoney(p.total),
              }))} />
            )}
          </Card>
          <Card title="Compras y gastos por tipo"
            subtitle={summary ? `${count.format(summary.purchases.count)} documentos registrados` : undefined}>
            {!summary && <div className={styles.listSkeleton} aria-label="Cargando compras" />}
            {summary && summary.purchases.count === 0 && <p className={styles.empty}>No hay compras en este período.</p>}
            {summary && summary.purchases.count > 0 && (
              <HBars label="Compras por tipo" rows={PURCHASE_ROWS.map(({ key, label }) => ({
                key, label, value: Number(summary.purchases[key]), text: formatMoney(summary.purchases[key]),
              }))} />
            )}
          </Card>
        </div>
      )}

      <p className={styles.note}>
        Los datos se actualizan por eventos: una venta o compra recién registrada puede tardar unos segundos en aparecer.
      </p>
    </div>
  )
}

export function DashboardRoute() {
  return <DashboardGuard><Dashboard /></DashboardGuard>
}
