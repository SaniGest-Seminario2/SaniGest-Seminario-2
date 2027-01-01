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
        <Button variant="secondary" onClick={() => setShowTable((v) => !v)} aria-pressed={showTable}>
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
            {MONTHLY_SERIES.map((s) => <li key={s.key}><i className={s.swatch} />{s.label}</li>)}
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
              {months.map((m) => (
                <tr key={m.key}>
                  <td>{monthLabel(m.from)}</td><td>{formatMoney(m.sales)}</td><td>{formatMoney(m.merchandise)}</td>
                  <td>{formatMoney(m.expenses)}</td><td>{formatMoney(m.difference)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  )
}
