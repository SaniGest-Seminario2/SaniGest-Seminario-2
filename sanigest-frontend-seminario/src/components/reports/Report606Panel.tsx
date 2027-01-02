import { Link } from 'react-router'
import { advanceOf, ITBIS_PARTS } from '@/services/purchases/purchaseTaxes'
import { ADDED_TAXES, addedTaxes } from '@/services/shared-ledger/addedTaxes'
import { CONCEPT_LABELS } from '@/services/shared-ledger/withholding'
import { StrongText } from '@/components/common/StrongText'
import { Indicators } from '@/components/common/Indicators'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Alert, Badge, DataTable, type Column } from '@/components/ui'
import { useGetReport606Query, useLazyGetFile606Query } from '@/apis/reports/report606Api'
import {
  costTypeLabel, paymentFormLabel, PROBLEM_LABELS, REASON_LABELS, type Excluded606,
  type Report606, type Row606, type Withheld606,
} from '@/services/reports/report606'
import { FilingPanel } from './FilingPanel'
import { useReportMonth } from '@/hooks/reports/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'
import { NO_ROWS } from '@/constants/reports'

const t = translator('reports')
const doc = translator('documents')

export const REPORT_606 = '606'

const KIND_LABELS = { NOTE: t('kind606_NOTE'), WITHHOLDING: t('kind606_WITHHOLDING') } as const

/** The amounts the row carries, one per line. */
const nonZeroTaxes = (reportRow: Row606, names: typeof ADDED_TAXES | typeof ITBIS_PARTS) => names.filter((tax) => toCents(reportRow.taxes[tax.name]) > 0n)
  .map((tax) => <small key={tax.name} className={styles.detail}>{tax.short}: {formatMoneyAmount(reportRow.taxes[tax.name])}</small>)

const ROWS: readonly Column<Row606>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (reportRow) => (
      <>
        <Link to={`/purchases/${reportRow.purchaseId}`}>{reportRow.ncf}</Link>
        {reportRow.kind !== 'PURCHASE' && <small className={styles.detail}>{KIND_LABELS[reportRow.kind]}</small>}
        {reportRow.modifiedNcf && <small className={styles.detail}>{t('modifies', { ncf: reportRow.modifiedNcf })}</small>}
        {reportRow.problems.length > 0 && <Badge tone="warning">{t('notInFile')}</Badge>}
      </>
    ),
  },
  { key: 'supplier', header: doc('supplier'), render: (reportRow) => <>{reportRow.supplierName}<small className={styles.detail}>{reportRow.taxId ?? t('noRnc')}</small></> },
  { key: 'date', header: doc('date'), render: (reportRow) => formatBusinessDate(reportRow.documentDate) },
  { key: 'type', header: t('costType'), render: (reportRow) => costTypeLabel(reportRow.costType) },
  { key: 'services', header: t('services'), align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.services) },
  { key: 'goods', header: t('goods'), align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.goods) },
  { key: 'itbis', header: 'ITBIS', render: (reportRow) => <>{formatMoneyAmount(reportRow.itbis)}{nonZeroTaxes(reportRow, ITBIS_PARTS)}</> },
  { key: 'taxes', header: t('otherTaxes'), render: (reportRow) => <>{formatMoneyAmount(addedTaxes(reportRow.taxes))}{nonZeroTaxes(reportRow, ADDED_TAXES)}</> },
  { key: 'itbisWithheld', header: doc('itbisWithheld'), align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.itbisWithheld) },
  { key: 'isrWithheld', header: doc('isrWithheld'), align: 'end', render: (reportRow) => formatMoneyAmount(reportRow.isrWithheld) },
  {
    key: 'payment', header: t('payment'),
    render: (reportRow) => <>{paymentFormLabel(reportRow.paymentForm)}{reportRow.paidOn && <small className={styles.detail}>{formatBusinessDate(reportRow.paidOn)}</small>}</>,
  },
]
const EXCLUDED: readonly Column<Excluded606>[] = [
  { key: 'number', header: doc('number'), render: (purchase) => <Link to={`/${purchase.reason === 'OPENING_BALANCE' ? 'payables' : 'purchases'}/${purchase.purchaseId}`}>{purchase.number}</Link> },
  { key: 'supplier', header: doc('supplier'), render: (purchase) => purchase.supplierName },
  { key: 'date', header: doc('date'), render: (purchase) => formatBusinessDate(purchase.documentDate) },
  { key: 'total', header: doc('total'), align: 'end', render: (purchase) => formatMoney(purchase.total) },
  { key: 'reason', header: doc('reason'), render: (purchase) => REASON_LABELS[purchase.reason] },
]
const WITHHELD: readonly Column<Withheld606>[] = [
  { key: 'concept', header: doc('concept'), render: (withholding) => `${withholding.concept.startsWith('ISR') ? 'ISR' : 'ITBIS'} · ${CONCEPT_LABELS[withholding.concept]}` },
  { key: 'form', header: t('filedIn'), render: (withholding) => (withholding.concept.startsWith('ISR') ? 'IR-17' : 'IT-1') },
  { key: 'rate', header: t('rate'), align: 'end', render: (withholding) => `${trimPercent(withholding.rate)} %` },
  { key: 'base', header: t('base'), align: 'end', render: (withholding) => formatMoney(withholding.base) },
  { key: 'amount', header: t('withheld'), align: 'end', render: (withholding) => formatMoney(withholding.amount) },
]

/** It also requires `PURCHASES_READ` and `EXPENSES_READ`. */
export function Report606Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const query = useGetReport606Query({ companyId, month }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <MonthPicker month={month} onChange={selectMonth} />
      <FilingPanel key={month} companyId={companyId} month={month} form="606" />
      <TaxReportResult format={REPORT_606} query={query}>
        {(report) => <Report606Content key={month} companyId={companyId} report={report} />}
      </TaxReportResult>
    </>
  )
}

function Report606Content({ companyId, report }: { companyId: number; report: Report606 }) {
  const [fetchFile] = useLazyGetFile606Query()
  const { month, rows, totals, excluded, drafts, withheld } = report
  const problems = rows.filter((row) => row.problems.length > 0)
  const ready = rows.length - problems.length
  // A month can be negative if it only has credit notes.
  const advance = advanceOf(totals.itbis, totals.taxes)
  return (
    <>
      <Indicators items={[
        { label: t('invoicedNet'), value: formatMoney(totals.invoiced) }, { label: t('invoicedItbis'), value: formatMoney(totals.itbis) },
        ...(advance === totals.itbis ? [] : [{ label: t('advanceItbis'), value: formatMoney(advance) }]),
        { label: doc('itbisWithheld'), value: formatMoney(totals.itbisWithheld) }, { label: doc('isrWithheld'), value: formatMoney(totals.isrWithheld) },
      ]} />
      <MissingTaxId taxId={report.taxId} />
      {drafts > 0 && (
        <Alert>
          <StrongText as={(text) => <Link to="/purchases">{text}</Link>}>{t('drafts606', { count: drafts })}</StrongText>
        </Alert>
      )}
      {problems.length > 0 && (
        <Alert variant="error" title={t('problems', { count: problems.length })}>
          <p>{t('problems606')}</p>
          <ul className={styles.problems}>
            {problems.map((problem, index) => (
              <li key={index}>
                {t('problemOf', { ncf: problem.ncf, name: problem.supplierName, problems: problem.problems.map((part) => PROBLEM_LABELS[part]).join('. ') })}{' '}
                {problem.problems.includes('TAX_ID')
                  ? <Link to={`/suppliers/${problem.supplierId}/edit`}>{t('completeSupplier')}</Link>
                  : <Link to={`/purchases/${problem.purchaseId}`}>{t('viewReceipt')}</Link>}
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_606} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {(due) => (rows.length === 0 ? `${NO_ROWS}. ${t('zero606', { due })}` : t('fileLine', { ready, total: rows.length, due }))}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption={t('rows606')} columns={ROWS} rows={rows} rowKey={(reportRow) => `${reportRow.kind}${reportRow.purchaseId}${reportRow.number}`} />}
      {excluded.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>{t('outside606')}</h2>
          <DataTable caption={t('outside606')} columns={EXCLUDED} rows={excluded} rowKey={(purchase) => purchase.purchaseId} />
        </section>
      )}
      {withheld.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>{t('withheldMonth')}</h2>
          <DataTable caption={t('withheldMonth')} columns={WITHHELD} rows={withheld} rowKey={(withholding) => `${withholding.concept}${withholding.rate}`} />
        </section>
      )}
      <p className={styles.note}>
        {t('note606')}
      </p>
    </>
  )
}
