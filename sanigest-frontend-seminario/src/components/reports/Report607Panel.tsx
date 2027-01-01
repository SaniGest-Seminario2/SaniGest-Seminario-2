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
    render: (r) => (
      <>
        <Link to={`/invoices/${r.invoiceId}`}>{r.ncf}</Link>
        {r.kind !== 'INVOICE' && <small className={styles.detail}>{KIND_LABELS[r.kind]}</small>}
        {r.modifiedNcf && <small className={styles.detail}>{t('modifies', { ncf: r.modifiedNcf })}</small>}
        {r.problems.length > 0 && <Badge tone="warning">{t('notInFile')}</Badge>}
      </>
    ),
  },
  { key: 'customer', header: doc('customer'), render: (r) => <>{r.customerName}<small className={styles.detail}>{r.taxId ?? t('noDocument')}</small></> },
  { key: 'date', header: doc('date'), render: (r) => formatBusinessDate(r.issueDate) },
  {
    key: 'amount', header: t('netAmount'),
    render: (r) => <>{formatMoneyAmount(r.amount)}{r.incomeType !== 'OPERATIONS' && <small className={styles.detail}>{INCOME_TYPE_LABELS[r.incomeType]}</small>}</>,
  },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (r) => formatMoneyAmount(r.itbis) },
  { key: 'itbisWithheld', header: doc('itbisWithheld'), align: 'end', render: (r) => formatMoneyAmount(r.itbisWithheld) },
  {
    key: 'isrWithheld', header: doc('isrWithheld'),
    render: (r) => <>{formatMoneyAmount(r.isrWithheld)}{r.withheldOn && <small className={styles.detail}>{formatBusinessDate(r.withheldOn)}</small>}</>,
  },
  {
    key: 'taxes', header: t('otherTaxes'),
    render: (r) => (
      <>
        {formatMoneyAmount(addedTaxes(r.taxes))}
        {usedTaxes(r.taxes).map((t) => <small key={t.name} className={styles.detail}>{t.short}: {formatMoneyAmount(r.taxes[t.name])}</small>)}
      </>
    ),
  },
  {
    key: 'payment', header: t('paymentForm'),
    render: (r) => usedPaymentForms(r.paymentForms).map((form) => (
      <div key={form}>{PAYMENT_FORM_LABELS[form]}<small className={styles.detail}>{formatMoneyAmount(r.paymentForms[form])}</small></div>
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
        {(report) => <Report key={month} companyId={companyId} report={report} />}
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

function Report({ companyId, report }: { companyId: number; report: Report607 }) {
  const [fetchFile] = useLazyGetFile607Query()
  const { month, rows, totals, consumer, electronic, drafts, withheld } = report
  const problems = rows.filter((r) => r.problems.length > 0)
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
            {problems.map((r) => (
              <li key={r.ncf}>
                {t('problemOf', { ncf: r.ncf, name: r.customerName, problems: r.problems.map((p) => PROBLEM_607_LABELS[p]).join('. ') })}{' '}
                <Link to={`/invoices/${r.invoiceId}`}>{t('viewInvoice')}</Link>
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_607} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {(due) => whatToSend(rows.length, ready, consumer.count, electronic, due)}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption={t('rows607')} columns={ROWS} rows={rows} rowKey={(r) => r.ncf} />}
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
