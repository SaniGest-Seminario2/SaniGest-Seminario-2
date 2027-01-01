import { Link } from 'react-router'
import { INCOME_TYPE_LABELS } from '@/types/invoices'
import { addedTaxes, usedTaxes } from '@/services/shared-ledger/addedTaxes'
import { StrongText } from '@/components/common/StrongText'
import { Indicators } from '@/components/common/Indicators'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Alert, Badge, DataTable, Panel, type Column } from '@/components/ui'
import { useGetReport607Query, useLazyGetFile607Query } from '@/apis/reports/salesTaxReportsApi'
import { PAYMENT_FORM_LABELS, PROBLEM_607_LABELS, usedPaymentForms, type Report607, type Row607 } from '@/services/reports/salesTaxReports'
import { FilingPanel } from './FilingPanel'
import { ONLY_CONSUMER } from '@/services/reports/officialTexts'
import { useReportMonth } from '@/hooks/reports/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'
import { CONSUMER_SUMMARY } from '@/constants/reports'

const t = translator('reports')
const doc = translator('documents')

export const REPORT_607 = '607'

const KIND_LABELS = { CREDIT_NOTE: doc('creditNote'), WITHHOLDING: t('kind606_WITHHOLDING') } as const

const ROWS: readonly Column<Row607>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (reportRow) => (
      <>
        <Link to={`/invoices/${reportRow.invoiceId}`}>{reportRow.ncf}</Link>
        {reportRow.kind !== 'INVOICE' && <small className={styles.detail}>{KIND_LABELS[reportRow.kind]}</small>}
        {reportRow.modifiedNcf && <small className={styles.detail}>{t('modifies', { ncf: reportRow.modifiedNcf })}</small>}
        {reportRow.problems.length > 0 && <Badge tone="warning">{t('notInFile')}</Badge>}
      </>
    ),
  },
  { key: 'customer', header: doc('customer'), render: (reportRow) => <>{reportRow.customerName}<small className={styles.detail}>{reportRow.taxId ?? t('noDocument')}</small></> },
  { key: 'date', header: doc('date'), render: (reportRow) => formatBusinessDate(reportRow.issueDate) },
  {
    key: 'amount', header: t('netAmount'),
    render: (reportRow) => <>{formatMoneyAmount(reportRow.amount)}{reportRow.incomeType !== 'OPERATIONS' && <small className={styles.detail}>{INCOME_TYPE_LABELS[reportRow.incomeType]}</small>}</>,
  },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.itbis) },
  { key: 'itbisWithheld', header: doc('itbisWithheld'), align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.itbisWithheld) },
  {
    key: 'isrWithheld', header: doc('isrWithheld'),
    render: (reportRow) => <>{formatMoneyAmount(reportRow.isrWithheld)}{reportRow.withheldOn && <small className={styles.detail}>{formatBusinessDate(reportRow.withheldOn)}</small>}</>,
  },
  {
    key: 'taxes', header: t('otherTaxes'),
    render: (reportRow) => (
      <>
        {formatMoneyAmount(addedTaxes(reportRow.taxes))}
        {usedTaxes(reportRow.taxes).map((usedTax) => <small key={usedTax.name} className={styles.detail}>{usedTax.short}: {formatMoneyAmount(reportRow.taxes[usedTax.name])}</small>)}
      </>
    ),
  },
  {
    key: 'payment', header: t('paymentForm'),
    render: (reportRow) => usedPaymentForms(reportRow.paymentForms).map((form) => (
      <div key={form}>{PAYMENT_FORM_LABELS[form]}<small className={styles.detail}>{formatMoneyAmount(reportRow.paymentForms[form])}</small></div>
    )),
  },
]

/** It also requires `INVOICES_READ` and `PAYMENTS_READ`. */
export function Report607Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const query = useGetReport607Query({ companyId, month }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <MonthPicker month={month} onChange={selectMonth} />
      <FilingPanel key={month} companyId={companyId} month={month} form="607" />
      <TaxReportResult format={REPORT_607} query={query}>
        {(report) => <Report607Content key={month} companyId={companyId} report={report} />}
      </TaxReportResult>
    </>
  )
}

function whatToSend(total: number, ready: number, consumer: number, electronic: number, due: string): string {
  if (ready > 0) return t('fileLine', { ready, total, due })
  if (consumer > 0) return t('consumerOnly', { option: ONLY_CONSUMER, due })
  if (total > 0) return t('noneReady', { due })
  return t(electronic > 0 ? 'onlyElectronic' : 'nothing607', { due })
}

function Report607Content({ companyId, report }: { companyId: number; report: Report607 }) {
  const [fetchFile] = useLazyGetFile607Query()
  const { month, rows, totals, consumer, electronic, drafts, withheld } = report
  const problems = rows.filter((row) => row.problems.length > 0)
  const ready = rows.length - problems.length
  return (
    <>
      <Indicators items={[
        { label: t('invoicedNet'), value: formatMoney(totals.invoiced) }, { label: t('invoicedItbis'), value: formatMoney(totals.itbis) },
        ...usedTaxes(totals.taxes).map(({ name, label }) => ({ label, value: formatMoney(totals.taxes[name]) })),
        { label: t('itbisWithheldFromYou'), value: formatMoney(totals.itbisWithheld) },
        { label: t('isrWithheldFromYou'), value: formatMoney(totals.isrWithheld) },
      ]} />
      <MissingTaxId taxId={report.taxId} />
      {drafts > 0 && (
        <Alert>
          <StrongText as={(text) => <Link to="/invoices">{text}</Link>}>{t('drafts607', { count: drafts })}</StrongText>
        </Alert>
      )}
      {electronic > 0 && (
        <Alert>
          {t('electronic', { count: electronic })}
        </Alert>
      )}
      {problems.length > 0 && (
        <Alert variant="error" title={t('problems', { count: problems.length })}>
          <p>{t('problems607')}</p>
          <ul className={styles.problems}>
            {problems.map((problem) => (
              <li key={problem.ncf}>
                {t('problemOf', { ncf: problem.ncf, name: problem.customerName, problems: problem.problems.map((part) => PROBLEM_607_LABELS[part]).join('. ') })}{' '}
                <Link to={`/invoices/${problem.invoiceId}`}>{t('viewInvoice')}</Link>
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_607} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {(due) => whatToSend(rows.length, ready, consumer.count, electronic, due)}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption={t('rows607')} columns={ROWS} rows={rows} rowKey={(reportRow) => reportRow.ncf} />}
      {consumer.count > 0 && (
        <Panel className={styles.report}>
          <div className={styles.head}><h2>{CONSUMER_SUMMARY}</h2></div>
          <p className={styles.note}>
            {t('consumerNote')}
          </p>
          <div className={`${styles.scroll} ${styles.after}`}>
            <table className={styles.table}>
              <caption className="visually-hidden">{CONSUMER_SUMMARY}</caption>
              <thead><tr><th scope="col">{t('dataHeader')}</th><th scope="col">{t('valueHeader')}</th></tr></thead>
              <tbody>
                <tr><th scope="row">{t('invoiceCount')}</th><td>{consumer.count}</td></tr>
                <tr><th scope="row">{t('invoicedAmount')}</th><td>{formatMoney(consumer.amount)}</td></tr>
                <tr><th scope="row">{t('invoicedItbis')}</th><td>{formatMoney(consumer.itbis)}</td></tr>
                {usedTaxes(consumer.taxes).map(({ name, label }) => (
                  <tr key={name}><th scope="row">{label}</th><td>{formatMoney(consumer.taxes[name])}</td></tr>
                ))}
                {usedPaymentForms(consumer.paymentForms).map((form) => (
                  <tr key={form}><th scope="row">{t('formWithTaxes', { form: PAYMENT_FORM_LABELS[form] })}</th><td>{formatMoney(consumer.paymentForms[form])}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
        </Panel>
      )}
      {(Number(withheld.itbis) > 0 || Number(withheld.isr) > 0) && (
        <p className={styles.note}>
          {t('withheldTotals', { itbis: formatMoney(withheld.itbis), isr: formatMoney(withheld.isr) })}
        </p>
      )}
      <p className={styles.note}>
        {t('note607')}
      </p>
    </>
  )
}
