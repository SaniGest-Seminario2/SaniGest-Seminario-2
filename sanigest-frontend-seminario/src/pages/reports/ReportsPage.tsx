import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { RangeToolbar } from '@/components/dashboard/RangeToolbar'
import { useRangeParams } from '@/hooks/dashboard/useRangeParams'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { downloadCsv } from '@/shared/lib/csv'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, PageHeader, Panel, Spinner, Tabs } from '@/components/ui'
import { useGetCashFlowQuery, useGetIncomeStatementQuery } from '@/apis/reports/reportsApi'
import { It1Panel, REPORT_IT1 } from '@/components/reports/It1Panel'
import { REPORTS_TITLE, INCOME_STATEMENT, CASH_FLOW, EXPORT_LABEL, BALANCES_DIFFER, NO_BALANCES, MONTH_CLOSING } from '@/constants/reports'
import { MonthClosingPanel } from '@/components/reports/MonthClosingPanel'
import { REPORT_606, Report606Panel } from '@/components/reports/Report606Panel'
import { REPORT_607, Report607Panel } from '@/components/reports/Report607Panel'
import { REPORT_608, Report608Panel } from '@/components/reports/Report608Panel'
import { useReportsAccess } from '@/hooks/access/reportsAccess'
import { balancesMatch, cashFlowRows, incomeRows, statementCsv, type StatementRow } from '@/services/reports/financialStatements'
import type { ReportParams, ReportRange } from '@/types/reports'
import styles from '@/components/reports/Reports.module.css'

const t = translator('reports')
const common = translator('common')
const doc = translator('documents')
const INCOME_PATH = '/reports/income-statement'
const CASH_FLOW_PATH = '/reports/cash-flow'
const MONTH_CLOSING_PATH = '/reports/month-closing'
const REPORT_606_PATH = '/reports/606'
const REPORT_607_PATH = '/reports/607'
const REPORT_608_PATH = '/reports/608'
const REPORT_IT1_PATH = '/reports/it1'
const FRESH = { refetchOnMountOrArgChange: true } as const

/** Behind VITE_FEATURE_REPORTS ("Página no encontrada") and `REPORTS_READ` and `FINANCE_READ` ("Sin acceso"). */
function ReportsGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useReportsAccess()
  if (!featureFlags.reports) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}

type ReportTab = {
  title: string
  fileName: string
  range: ReportRange
  rows?: readonly StatementRow[]
  indicators: readonly { label: string; value?: string }[]
  query: { error?: unknown; isFetching: boolean; refetch: () => unknown }
  /** The report's notices and criteria, below the table. */
  children?: ReactNode
}

function ReportView({ title, fileName, range, rows, indicators, query, children }: ReportTab) {
  const { canExport } = useReportsAccess()
  if (query.error && !query.isFetching) {
    return (
      <Alert variant="error" title={t('loadFailed')}>
        <p>{getErrorMessage(query.error)}</p>
        <Button variant="link" onClick={() => void query.refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  // When the period changes it waits for the new one (`currentData`): a report never shows figures from other dates. On returning
  // to the same period the last thing is seen while it updates, instead of emptying the screen.
  if (!rows) return <Spinner />
  return (
    <>
      <Indicators items={indicators.map(({ label, value }) => ({ label, value: value && formatMoney(value) }))} />
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>{title}</h2>
          {featureFlags.mockReports && <Badge tone="info">{common('mockBadge')}</Badge>}
          {canExport && (
            <Button variant="secondary" onClick={() => downloadCsv(`${fileName}_${range.from}_${range.to}.csv`, statementCsv(rows))}>
              {EXPORT_LABEL}
            </Button>
          )}
        </div>
        <div className={styles.scroll}>
          <table className={styles.table}>
            <caption className="visually-hidden">{title}</caption>
            <thead><tr><th scope="col">{doc('concept')}</th><th scope="col">{t('amount')}</th></tr></thead>
            <tbody>
              {rows.map((row, index) => (
                <tr key={index} className={styles[row.kind]}>
                  {row.amount === undefined
                    ? <th scope="rowgroup" colSpan={2}>{row.label}</th>
                    : <><th scope="row">{row.label}</th><td>{formatMoney(row.amount)}</td></>}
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
    <ReportView title={INCOME_STATEMENT} fileName={t('incomeFile')} range={params} rows={data && incomeRows(data)} query={query}
      indicators={[
        { label: t('netSales'), value: data?.netSales }, { label: t('grossProfit'), value: data?.grossProfit },
        { label: t('operatingExpenses'), value: data?.totalExpenses },
        { label: t('profitBeforeTax'), value: data?.profitBeforeTax },
      ]}>
      {data && data.uncosted.products > 0 && (
        <Alert title={t('uncostedTitle')}>
          {t('uncosted', { count: data.uncosted.products, sales: formatMoney(data.uncosted.sales) })}
        </Alert>
      )}
      <p className={styles.note}>
        {t('incomeNote')}
      </p>
    </ReportView>
  )
}

function CashFlowReport(params: ReportParams) {
  const query = useGetCashFlowQuery(params, FRESH)
  const data = query.currentData
  return (
    <ReportView title={CASH_FLOW} fileName={t('cashFlowFile')} range={params} rows={data && cashFlowRows(data)} query={query}
      indicators={[
        { label: t('operating'), value: data?.operating.net }, { label: t('investing'), value: data?.investing.net },
        { label: t('financing'), value: data?.financing.net }, { label: t('netChange'), value: data?.net },
      ]}>
      {data && data.openingBalance === null && <Alert>{NO_BALANCES}</Alert>}
      {data && !balancesMatch(data) && <Alert>{BALANCES_DIFFER}</Alert>}
      <p className={styles.note}>
        {t('cashFlowNote')}
      </p>
    </ReportView>
  )
}

function ReportsPage() {
  const companyId = useActiveCompanyId() ?? 0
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
      <PageHeader title={REPORTS_TITLE} description={t('pageDescription')} />
      {hasRange && <RangeToolbar {...params} fiscalYearStartMonth={fiscalYearStartMonth} />}
      {/* The tabs keep the period. */}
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

/** The 606 also uses purchases and expenses: `PURCHASES_READ` and `EXPENSES_READ`. */
export function Report606Route() {
  const { canRead, canRead606 } = useReportsAccess()
  return <ReportsGuard>{canRead && !canRead606 ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

/** The 607 and the 608 also use sales and collections: `INVOICES_READ` and `PAYMENTS_READ`. */
export function SalesFormatRoute() {
  const { canRead, canReadSalesFormats } = useReportsAccess()
  return <ReportsGuard>{canRead && !canReadSalesFormats ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

/** The IT-1 puts sales and purchases together: the permissions of the 606 and of the 607. */
export function It1Route() {
  const { canRead, canReadIt1 } = useReportsAccess()
  return <ReportsGuard>{canRead && !canReadIt1 ? <NoAccessPage /> : <ReportsPage />}</ReportsGuard>
}

export function ReportsIndexRoute() {
  // With nothing below, the screen would stay blank until the redirect finishes.
  return <><Navigate to={INCOME_PATH} replace /><ReportsRoute /></>
}
