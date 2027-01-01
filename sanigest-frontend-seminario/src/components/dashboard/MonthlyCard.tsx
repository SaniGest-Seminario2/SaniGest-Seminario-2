import { useState } from 'react'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { Button } from '@/components/ui'
import { useGetDailyPurchasesQuery, useGetDailySalesQuery } from '@/apis/dashboard/analyticsApi'
import { Card, CardError } from './Card'
import { MONTHLY_SERIES, monthLabel } from './chartSeries'
import { monthlyBalance, monthsRange } from '@/services/dashboard/months'
import { MonthlyChart } from './MonthlyChart'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

/** Sales against purchases and expenses of the last 6 months; the current month, up to today. */
export function MonthlyCard({ companyId }: { companyId: number }) {
  const [showTable, setShowTable] = useState(false)
  const range = monthsRange()
  const args = { companyId, ...range }
  const sales = useGetDailySalesQuery(args, { skip: !companyId })
  const purchases = useGetDailyPurchasesQuery(args, { skip: !companyId })
  const failed = (sales.error && !sales.currentData) || (purchases.error && !purchases.currentData)
  const months = sales.currentData && purchases.currentData
    ? monthlyBalance(range, sales.currentData.days, purchases.currentData.days) : undefined
  const hasData = months !== undefined && months.length > 0
  return (
    <Card title={t('monthly')} subtitle={t('monthlySubtitle')}
      actions={hasData && (
        <Button variant="secondary" onClick={() => setShowTable((previous) => !previous)} aria-pressed={showTable}>
          {showTable ? t('monthlyChart') : t('monthlyTable')}
        </Button>
      )}>
      {failed
        ? <CardError onRetry={() => { void sales.refetch(); void purchases.refetch() }}>{t('monthlyFailed')}</CardError>
        : !months && <div className={styles.chartSkeleton} aria-label={t('loadingMonthly')} />}
      {months?.length === 0 && <p className={styles.empty}>{t('nothingYet')}</p>}
      {hasData && !showTable && (
        <>
          <ul className={styles.legend} aria-label={t('monthlyLegend')}>
            {MONTHLY_SERIES.map((series) => <li key={series.key}><i className={series.swatch} />{series.label}</li>)}
          </ul>
          <MonthlyChart months={months} />
        </>
      )}
      {hasData && showTable && (
        <div className={styles.tableWrap}>
          <table className={styles.table}>
            <caption className="visually-hidden">{t('monthly')}</caption>
            <thead><tr><th>{t('month')}</th><th>{t('sales')}</th><th>{t('goods')}</th><th>{t('expenses')}</th><th>{t('difference')}</th></tr></thead>
            <tbody>
              {months.map((month) => (
                <tr key={month.key}>
                  <td>{monthLabel(month.from)}</td><td>{formatMoney(month.sales)}</td><td>{formatMoney(month.merchandise)}</td>
                  <td>{formatMoney(month.expenses)}</td><td>{formatMoney(month.difference)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}
