import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { RangeToolbar } from '@/features/dashboard/RangeToolbar'
import { useRangeParams } from '@/features/dashboard/model/useRangeParams'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { featureFlags } from '@/shared/config/env'
import { downloadCsv } from '@/shared/lib/csv'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, PageHeader, Panel, Spinner, Tabs } from '@/shared/ui'
import { useGetCashFlowQuery, useGetIncomeStatementQuery } from './api/reportsApi'
import { It1Panel, REPORT_IT1 } from './It1Panel'
import { MONTH_CLOSING, MonthClosingPanel } from './MonthClosingPanel'
import { REPORT_606, Report606Panel } from './Report606Panel'
import { REPORT_607, Report607Panel } from './Report607Panel'
import { REPORT_608, Report608Panel } from './Report608Panel'
import { useReportsAccess } from './model/reportsAccess'
import { balancesMatch, cashFlowRows, incomeRows, statementCsv, type StatementRow } from './model/statement'
import type { ReportParams, ReportRange } from './model/types'
import styles from './Reports.module.css'

export const REPORTS_TITLE = 'Reportes financieros'
export const INCOME_STATEMENT = 'Estado de resultados'
export const CASH_FLOW = 'Flujo de efectivo'
export const EXPORT_LABEL = 'Exportar CSV'
export const BALANCES_DIFFER = 'La variación no coincide con la diferencia entre los saldos: hay movimientos sin cuenta, o '
  + 'cuentas cuyo saldo de partida es posterior o falta.'
export const NO_BALANCES = 'Para ver el saldo inicial y final, fija el saldo de partida de tus cuentas en Ingresos y egresos.'
const INCOME_PATH = '/reports/income-statement'
const CASH_FLOW_PATH = '/reports/cash-flow'
const MONTH_CLOSING_PATH = '/reports/month-closing'
const REPORT_606_PATH = '/reports/606'
const REPORT_607_PATH = '/reports/607'
const REPORT_608_PATH = '/reports/608'
const REPORT_IT1_PATH = '/reports/it1'
const FRESH = { refetchOnMountOrArgChange: true } as const

/** Detrás de VITE_FEATURE_REPORTS ("Página no encontrada") y de `REPORTS_READ` y `FINANCE_READ` ("Sin acceso"). */
function ReportsGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useReportsAccess()
  if (!featureFlags.reports) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}

type Report = {
  title: string
  fileName: string
  range: ReportRange
  rows?: readonly StatementRow[]
  indicators: readonly { label: string; value?: string }[]
  query: { error?: unknown; isFetching: boolean; refetch: () => unknown }
  /** Avisos y criterios del reporte, bajo la tabla. */
  children?: ReactNode
}

function ReportView({ title, fileName, range, rows, indicators, query, children }: Report) {
  const { canExport } = useReportsAccess()
  if (query.error && !query.isFetching) {
    return (
      <Alert variant="error" title="No se pudo cargar el reporte">
        <p>{getErrorMessage(query.error)}</p>
        <Button variant="link" onClick={() => void query.refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  // Al cambiar de período se espera al nuevo (`currentData`): un reporte nunca muestra cifras de otras fechas. Al volver al mismo
  // período se ve lo último mientras se actualiza, en vez de vaciar la pantalla.
  if (!rows) return <Spinner />
  return (
    <>
      <Indicators items={indicators.map(({ label, value }) => ({ label, value: value && formatMoney(value) }))} />
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>{title}</h2>
          {featureFlags.mockReports && <Badge tone="info">Datos de prueba</Badge>}
          {canExport && (
            <Button variant="secondary" onClick={() => downloadCsv(`${fileName}_${range.from}_${range.to}.csv`, statementCsv(rows))}>
              {EXPORT_LABEL}
            </Button>
          )}
        </div>
        <div className={styles.scroll}>
          <table className={styles.table}>
            <caption className="visually-hidden">{title}</caption>
            <thead><tr><th scope="col">Concepto</th><th scope="col">Importe</th></tr></thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i} className={styles[r.kind]}>
                  {r.amount === undefined
                    ? <th scope="rowgroup" colSpan={2}>{r.label}</th>
                    : <><th scope="row">{r.label}</th><td>{formatMoney(r.amount)}</td></>}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      {children}
    </>
  )
}

function IncomeStatementReport(params: ReportParams) {
  const query = useGetIncomeStatementQuery(params, FRESH)
  const data = query.currentData
  return (
    <ReportView title={INCOME_STATEMENT} fileName="estado_de_resultados" range={params} rows={data && incomeRows(data)} query={query}
      indicators={[
        { label: 'Ventas netas', value: data?.netSales }, { label: 'Utilidad bruta', value: data?.grossProfit },
        { label: 'Gastos operativos', value: data?.totalExpenses },
        { label: 'Utilidad antes de impuestos', value: data?.profitBeforeTax },
      ]}>
      {data && data.uncosted.products > 0 && (
        <Alert title="Hay ventas sin costo conocido">
          {data.uncosted.products === 1 ? 'Un producto vendido no tiene' : `${data.uncosted.products} productos vendidos no tienen`}{' '}
          costo en su ficha ni ninguna compra. Sus ventas ({formatMoney(data.uncosted.sales)}) no restan costo, así que la utilidad real es menor.
        </Alert>
      )}
      <p className={styles.note}>
        Por fecha de factura y de compra, se hayan cobrado o pagado o no, y sin ITBIS. El costo de ventas usa el costo promedio de
        cada producto, contando su existencia inicial. Una nota de crédito resta en su propia fecha, no en la de su factura. Los activos no son gasto y no se calcula
        depreciación ni impuesto sobre la renta. La amortización de préstamos no se incluye: registra sus intereses aparte, en
        Otros egresos.
      </p>
    </ReportView>
  )
}

function CashFlowReport(params: ReportParams) {
  const query = useGetCashFlowQuery(params, FRESH)
  const data = query.currentData
  return (
    <ReportView title={CASH_FLOW} fileName="flujo_de_efectivo" range={params} rows={data && cashFlowRows(data)} query={query}
      indicators={[
        { label: 'Operación', value: data?.operating.net }, { label: 'Inversión', value: data?.investing.net },
        { label: 'Financiamiento', value: data?.financing.net }, { label: 'Variación neta', value: data?.net },
      ]}>
      {data && data.openingBalance === null && <Alert>{NO_BALANCES}</Alert>}
      {data && !balancesMatch(data) && <Alert>{BALANCES_DIFFER}</Alert>}
      <p className={styles.note}>
        Dinero que entró y salió en el período, con ITBIS: los mismos movimientos de Ingresos y egresos, sin transferencias internas
        ni anulados.
      </p>
    </ReportView>
  )
}

function ReportsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) ?? 0
  const { pathname, search } = useLocation()
  const params = useRangeParams('month')
  const { fiscalYearStartMonth } = useDocumentDefaults(companyId)
  const isCashFlow = pathname === CASH_FLOW_PATH
  const isClosing = pathname === MONTH_CLOSING_PATH
  const is606 = pathname === REPORT_606_PATH
  const is607 = pathname === REPORT_607_PATH
  const is608 = pathname === REPORT_608_PATH
  const isIt1 = pathname === REPORT_IT1_PATH
  const hasRange = !isClosing && !is606 && !is607 && !is608 && !isIt1
  const { canRead606, canReadSalesFormats, canReadIt1 } = useReportsAccess()
  const Report = isCashFlow ? CashFlowReport : IncomeStatementReport
  return (
    <div className={styles.page}>
      <PageHeader title={REPORTS_TITLE} description="Cuánto ganó la empresa y cómo se movió su efectivo." />
      {hasRange && <RangeToolbar {...params} fiscalYearStartMonth={fiscalYearStartMonth} />}
      {/* Las pestañas conservan el período. */}
      <Tabs label={REPORTS_TITLE} items={[
        { to: `${INCOME_PATH}${search}`, label: INCOME_STATEMENT, active: hasRange && !isCashFlow },
        { to: `${CASH_FLOW_PATH}${search}`, label: CASH_FLOW, active: isCashFlow },
        { to: `${MONTH_CLOSING_PATH}${search}`, label: MONTH_CLOSING, active: isClosing },
        ...(canRead606 ? [{ to: `${REPORT_606_PATH}${search}`, label: REPORT_606, active: is606 }] : []),
        ...(canReadSalesFormats ? [
          { to: `${REPORT_607_PATH}${search}`, label: REPORT_607, active: is607 },
          { to: `${REPORT_608_PATH}${search}`, label: REPORT_608, active: is608 },
        ] : []),
        ...(canReadIt1 ? [{ to: `${REPORT_IT1_PATH}${search}`, label: REPORT_IT1, active: isIt1 }] : []),
      ]}>
        <div className={styles.page}>
          {isClosing && companyId > 0 && <MonthClosingPanel companyId={companyId} />}
          {is606 && companyId > 0 && <Report606Panel companyId={companyId} />}
          {is607 && companyId > 0 && <Report607Panel companyId={companyId} />}
          {is608 && companyId > 0 && <Report608Panel companyId={companyId} />}
          {isIt1 && companyId > 0 && <It1Panel companyId={companyId} />}
          {hasRange && params.range && companyId > 0 && <Report companyId={companyId} from={params.range.from} to={params.range.to} />}
        </div>
      </Tabs>
    </div>
  )
}

export function ReportsRoute() {
  return <ReportsGuard><ReportsPage /></ReportsGuard>
}

/** El 606 usa además las compras y los gastos: `PURCHASES_READ` y `EXPENSES_READ`. */
export function Report606Route() {
  const { canRead, canRead606 } = useReportsAccess()
  return <ReportsGuard>{canRead && !canRead606 ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

/** El 607 y el 608 usan además las ventas y los cobros: `INVOICES_READ` y `PAYMENTS_READ`. */
export function SalesFormatRoute() {
  const { canRead, canReadSalesFormats } = useReportsAccess()
  return <ReportsGuard>{canRead && !canReadSalesFormats ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

/** El IT-1 junta las ventas y las compras: los permisos del 606 y del 607. */
export function It1Route() {
  const { canRead, canReadIt1 } = useReportsAccess()
  return <ReportsGuard>{canRead && !canReadIt1 ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

export function ReportsIndexRoute() {
  // Sin nada debajo, la pantalla quedaría en blanco hasta que termina la redirección.
  return <><Navigate to={INCOME_PATH} replace /><ReportsRoute /></>
}
