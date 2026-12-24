import { useState } from 'react'
import { formatMoney } from '@/shared/lib/money'
import { Button } from '@/shared/ui'
import { useGetDailyPurchasesQuery, useGetDailySalesQuery } from './api/analyticsApi'
import { Card, CardError } from './Card'
import { MONTHLY_SERIES, monthLabel } from './chartSeries'
import { monthlyBalance, monthsRange } from './model/months'
import { MonthlyChart } from './MonthlyChart'
import styles from './Dashboard.module.css'

/** Ventas contra compras y gastos de los últimos 6 meses; el mes en curso, hasta hoy. */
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
    <Card title="Ventas y gastos por mes" subtitle="Últimos 6 meses; el actual, hasta hoy. No incluye la compra de activos"
      actions={hasData && (
        <Button variant="secondary" onClick={() => setShowTable((v) => !v)} aria-pressed={showTable}>
          {showTable ? 'Ver gráfico por mes' : 'Ver tabla por mes'}
        </Button>
      )}>
      {failed
        ? <CardError onRetry={() => { void sales.refetch(); void purchases.refetch() }}>No se pudieron cargar las ventas y gastos por mes.</CardError>
        : !months && <div className={styles.chartSkeleton} aria-label="Cargando ventas y gastos por mes" />}
      {months?.length === 0 && <p className={styles.empty}>Aún no hay ventas ni compras registradas.</p>}
      {hasData && !showTable && (
        <>
          <ul className={styles.legend} aria-label="Leyenda de ventas y gastos">
            {MONTHLY_SERIES.map((s) => <li key={s.key}><i className={s.swatch} />{s.label}</li>)}
          </ul>
          <MonthlyChart months={months} />
        </>
      )}
      {hasData && showTable && (
        <div className={styles.tableWrap}>
          <table className={styles.table}>
            <caption className="visually-hidden">Ventas y gastos por mes</caption>
            <thead><tr><th>Mes</th><th>Ventas</th><th>Mercancía</th><th>Gastos</th><th>Diferencia</th></tr></thead>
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
