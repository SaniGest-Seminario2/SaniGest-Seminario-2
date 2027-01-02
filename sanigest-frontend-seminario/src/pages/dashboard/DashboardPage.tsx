import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { getErrorMessage } from '@/errors/apiError'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, PageHeader } from '@/components/ui'
import { useGetAnalyticsSummaryQuery, useGetDailySalesQuery, useGetTopProductsQuery } from '@/apis/dashboard/analyticsApi'
import { AlertsCard } from '@/components/dashboard/AlertsCard'
import { Card, CardBoundary } from '@/components/dashboard/Card'
import { DashboardGuard } from '@/components/dashboard/DashboardGuard'
import { groupByPeriod, changeOf, granularityOf } from '@/services/dashboard/salesByPeriod'
import { ExpiringLotsCard } from '@/components/dashboard/ExpiringLotsCard'
import { DEFAULT_DASHBOARD_PERIOD, previousRange } from '@/services/dashboard/period'
import type { AnalyticsSummary, PurchaseTotals } from '@/types/dashboard'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { locale, translator } from '@/shared/i18n'
import { useRangeParams } from '@/hooks/dashboard/useRangeParams'
import { bucketTitle, SERIES } from '@/components/dashboard/chartSeries'
import { LowStockCard } from '@/components/dashboard/LowStockCard'
import { MonthlyCard } from '@/components/dashboard/MonthlyCard'
import { ProInsightsCard } from '@/components/dashboard/ProInsightsCard'
import { ProjectionCard } from '@/components/dashboard/ProjectionCard'
import { RangeToolbar } from '@/components/dashboard/RangeToolbar'
import { ReceivablesCard } from '@/components/dashboard/ReceivablesCard'
import { SalesChart } from '@/components/dashboard/SalesChart'
import styles from '@/components/dashboard/Dashboard.module.css'

const t = translator('dashboard')
const common = translator('common')
const doc = translator('documents')

export const DASHBOARD_TITLE = 'Dashboard'
const count = new Intl.NumberFormat(locale)
const quantity = new Intl.NumberFormat(locale, { maximumFractionDigits: 2 })
const percent = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 1, signDisplay: 'exceptZero' })
const TOP_LIMIT = 10
const TOP_COLLAPSED = 5

const PURCHASE_ROWS: readonly { key: keyof Omit<PurchaseTotals, 'count' | 'total'>; label: string }[] = [
  { key: 'purchases', label: t('goods') }, { key: 'expenses', label: t('expenses') }, { key: 'assets', label: t('assets') },
]

type KpiCard = { label: string; value?: string; change?: number | null; hint?: string; inverse?: boolean }

/** Variation against the previous period: arrow + sign + text, never only color. */
function KpiChange({ value, inverse = false }: { value: number | null | undefined; inverse?: boolean }) {
  if (value === undefined) return null
  if (value === null) return <span className={styles.changeNone}>{t('noPrevious')}</span>
  const good = inverse ? value < 0 : value > 0
  const tone = value === 0 ? styles.changeNone : good ? styles.changeUp : styles.changeDown
  return (
    <span className={tone}>
      <span aria-hidden="true">{value > 0 ? '▲' : value < 0 ? '▼' : '='}</span> {t('versusPrevious', { percent: percent.format(value) })}
    </span>
  )
}

function KpiCards({ items }: { items: readonly KpiCard[] }) {
  return (
    <div className={styles.kpis}>
      {items.map((kpi) => (
        <div key={kpi.label} className={styles.kpi}>
          <small>{kpi.label}</small>
          <strong>{kpi.value ?? <span className={styles.skeleton} aria-label={t('loadingShort')} />}</strong>
          {kpi.hint && <span className={styles.changeNone}>{kpi.hint}</span>}
          <KpiChange value={kpi.change} inverse={kpi.inverse} />
        </div>
      ))}
    </div>
  )
}

/** Horizontal bars of a single series: name and value in text, the bar only gives the proportion. */
function HorizontalBars({ rows, label }: { rows: readonly { key: string; label: string; sub?: string; value: number; text: string }[]; label: string }) {
  const max = Math.max(0, ...rows.map((row) => row.value))
  return (
    <ol className={styles.hbars} aria-label={label}>
      {rows.map((row) => (
        <li key={row.key}>
          <div className={styles.hbarHead}>
            <span className={styles.hbarName} title={row.label}>{row.label}{row.sub && <small>{row.sub}</small>}</span>
            <span className={styles.value}>{row.text}</span>
          </div>
          <span className={styles.track}>
            {row.value > 0 && <span className={styles.fill} style={{ width: `${(row.value / max) * 100}%` }} />}
          </span>
        </li>
      ))}
    </ol>
  )
}

const kpisOf = (text: AnalyticsSummary | undefined, prev: AnalyticsSummary | undefined): KpiCard[] => [
  { label: t('totalSold'), value: text && formatMoney(text.sales.total), change: text && prev ? changeOf(text.sales.total, prev.sales.total) : undefined },
  { label: t('sales'), value: text && count.format(text.sales.count), change: text && prev ? changeOf(String(text.sales.count), String(prev.sales.count)) : undefined },
  { label: t('averageTicket'), value: text && formatMoney(text.sales.averageTicket),
    change: text && prev ? changeOf(text.sales.averageTicket, prev.sales.averageTicket) : undefined },
  { label: t('costs'), value: text && formatMoney(text.purchases.total), inverse: true,
    change: text && prev ? changeOf(text.purchases.total, prev.purchases.total) : undefined },
  { label: t('netResult'), value: text && formatMoney(text.net), hint: text ? t('netHint') : undefined },
]

function DashboardContent() {
  const companyId = useActiveCompanyId() ?? 0
  const { canRead: canReadReceivables } = useReceivablesAccess()
  const { canRead: canReadProducts, canSeeHistory: canReadLots } = useProductsAccess()
  const { lowStockAlert, expiryAlertDays } = useDocumentDefaults(companyId)
  const showLowStock = lowStockAlert && canReadProducts
  const showExpiring = expiryAlertDays.length > 0 && canReadLots
  const canReadInsights = usePermission('INSIGHTS_READ')
  const params = useRangeParams(DEFAULT_DASHBOARD_PERIOD)
  const { from, to, error, range } = params
  const [showTable, setShowTable] = useState(false)
  const [showAllProducts, setShowAllProducts] = useState(false)
  const [groupVariants, setGroupVariants] = useState(false)
  const skip = !companyId || range === null
  const args = { companyId, from, to }

  const summaryQuery = useGetAnalyticsSummaryQuery(args, { skip })
  const previousQuery = useGetAnalyticsSummaryQuery({ companyId, ...(range ? previousRange(range) : {}) }, { skip })
  const dailyQuery = useGetDailySalesQuery(args, { skip })
  const topQuery = useGetTopProductsQuery({ ...args, limit: TOP_LIMIT, ...(groupVariants && { groupVariants }) }, { skip })
  const summary = summaryQuery.data
  const loadError = summaryQuery.error ?? dailyQuery.error ?? topQuery.error

  const daily = dailyQuery.data
  const granularity = daily ? granularityOf(daily.range.from, daily.range.to) : 'day'
  const salesBy = t(`salesBy_${granularity}`)
  const buckets = daily ? groupByPeriod(daily.range.from, daily.range.to, daily.days, granularity) : []
  const hasSales = buckets.some((bucket) => bucket.count > 0)
  const products = topQuery.data?.products ?? []
  const visibleProducts = showAllProducts ? products : products.slice(0, TOP_COLLAPSED)
  const retry = () => { void summaryQuery.refetch(); void dailyQuery.refetch(); void topQuery.refetch() }

  return (
    <div className={styles.dashboard}>
      <PageHeader title={DASHBOARD_TITLE} description={t('pageDescription')} />

      {(canReadReceivables || showLowStock || showExpiring) && (
        <div className={styles.columns}>
          {canReadReceivables && <CardBoundary><ReceivablesCard companyId={companyId} /></CardBoundary>}
          <div className={styles.stack}>
            {showLowStock && <CardBoundary><LowStockCard companyId={companyId} /></CardBoundary>}
            {showExpiring && <CardBoundary><ExpiringLotsCard companyId={companyId} alertDays={expiryAlertDays} /></CardBoundary>}
          </div>
        </div>
      )}
      {canReadInsights
        ? (
          <div className={styles.columns}>
            <CardBoundary><AlertsCard companyId={companyId} /></CardBoundary>
            <CardBoundary><ProjectionCard companyId={companyId} /></CardBoundary>
          </div>
        )
        : <ProInsightsCard />}
      <CardBoundary><MonthlyCard companyId={companyId} /></CardBoundary>

      <h2 className={styles.sectionTitle}>{t('byPeriod')}</h2>
      <RangeToolbar {...params} />

      {loadError !== undefined && !error && (
        <Alert variant="error" title={t('loadFailed')}>
          <p>{getErrorMessage(loadError)}</p>
          <Button variant="link" onClick={retry}>{common('retry')}</Button>
        </Alert>
      )}

      {!error && <KpiCards items={kpisOf(summary, previousQuery.data)} />}

      {!error && (
        <Card title={salesBy}
          subtitle={summary ? t('cashAndCredit', { cash: formatMoney(summary.sales.cash), credit: formatMoney(summary.sales.credit) }) : undefined}
          actions={hasSales && (
            <Button variant="secondary" onClick={() => setShowTable((previous) => !previous)} aria-pressed={showTable}>
              {showTable ? t('showChart') : t('showTable')}
            </Button>
          )}>
          {dailyQuery.isFetching && !daily && <div className={styles.chartSkeleton} aria-label={t('loadingChart')} />}
          {daily && !hasSales && <p className={styles.empty}>{t('noSales')}</p>}
          {daily && hasSales && !showTable && (
            <>
              <ul className={styles.legend} aria-label={t('legend')}>
                {SERIES.map((series) => <li key={series.key}><i className={series.swatch} />{series.label}</li>)}
              </ul>
              <SalesChart buckets={buckets} granularity={granularity} />
            </>
          )}
          {daily && hasSales && showTable && (
            <div className={styles.tableWrap}>
              <table className={styles.table}>
                <caption className="visually-hidden">{salesBy}</caption>
                <thead><tr><th>{t('period')}</th><th>{t('cash')}</th><th>{t('credit')}</th><th>{doc('total')}</th><th>{t('sales')}</th></tr></thead>
                <tbody>
                  {buckets.map((bucket) => (
                    <tr key={bucket.key}>
                      <td>{bucketTitle(bucket, granularity)}</td><td>{formatMoney(bucket.cash)}</td><td>{formatMoney(bucket.credit)}</td>
                      <td>{formatMoney(bucket.total)}</td><td>{count.format(bucket.count)}</td>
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
          <Card title={t('topProducts')} subtitle={t('topSubtitle')}
            actions={(
              <div className={styles.cardActions}>
                {topQuery.data?.hasVariants && (
                  <Button variant="link" aria-pressed={groupVariants} onClick={() => setGroupVariants((previous) => !previous)}>
                    {t('groupVariants')}
                  </Button>
                )}
                {products.length > TOP_COLLAPSED && (
                  <Button variant="link" onClick={() => setShowAllProducts((previous) => !previous)}>
                    {showAllProducts ? t('showLess') : t('showTop', { n: products.length })}
                  </Button>
                )}
              </div>
            )}>
            {!topQuery.data && <div className={styles.listSkeleton} aria-label={t('loadingProducts')} />}
            {topQuery.data && products.length === 0 && <p className={styles.empty}>{t('noSales')}</p>}
            {products.length > 0 && (
              <HorizontalBars label={t('topProducts')} rows={visibleProducts.map((visibleProduct) => ({
                key: visibleProduct.productId, label: visibleProduct.productName,
                sub: t(visibleProduct.itemType === 'SERVICE' ? 'soldServices' : 'soldUnits', { quantity: quantity.format(Number(visibleProduct.quantity)) }),
                value: Number(visibleProduct.total), text: formatMoney(visibleProduct.total),
              }))} />
            )}
          </Card>
          <Card title={t('purchasesByType')}
            subtitle={summary ? t('documentsRecorded', { n: count.format(summary.purchases.count) }) : undefined}>
            {!summary && <div className={styles.listSkeleton} aria-label={t('loadingPurchases')} />}
            {summary && summary.purchases.count === 0 && <p className={styles.empty}>{t('noPurchases')}</p>}
            {summary && summary.purchases.count > 0 && (
              <HorizontalBars label={t('purchasesChart')} rows={PURCHASE_ROWS.map(({ key, label }) => ({
                key, label, value: Number(summary.purchases[key]), text: formatMoney(summary.purchases[key]),
              }))} />
            )}
          </Card>
        </div>
      )}

      <p className={styles.note}>
        {t('eventsNote')}
      </p>
    </div>
  )
}

export function DashboardRoute() {
  return <DashboardGuard><DashboardContent /></DashboardGuard>
}
