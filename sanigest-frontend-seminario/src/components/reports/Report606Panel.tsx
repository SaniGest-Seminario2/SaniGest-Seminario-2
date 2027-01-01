import { Link } from 'react-router'
import { advanceOf, ITBIS_PARTS } from '@/services/purchases/taxes'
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
const parts = (r: Row606, names: typeof ADDED_TAXES | typeof ITBIS_PARTS) => names.filter((t) => toCents(r.taxes[t.name]) > 0n)
  .map((t) => <small key={t.name} className={styles.detail}>{t.short}: {formatMoneyAmount(r.taxes[t.name])}</small>)

const ROWS: readonly Column<Row606>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (r) => (
      <>
        <Link to={`/purchases/${r.purchaseId}`}>{r.ncf}</Link>
        {r.kind !== 'PURCHASE' && <small className={styles.detail}>{KIND_LABELS[r.kind]}</small>}
        {r.modifiedNcf && <small className={styles.detail}>{t('modifies', { ncf: r.modifiedNcf })}</small>}
        {r.problems.length > 0 && <Badge tone="warning">{t('notInFile')}</Badge>}
      </>
    ),
  },
  { key: 'supplier', header: doc('supplier'), render: (r) => <>{r.supplierName}<small className={styles.detail}>{r.taxId ?? t('noRnc')}</small></> },
  { key: 'date', header: doc('date'), render: (r) => formatBusinessDate(r.documentDate) },
  { key: 'type', header: t('costType'), render: (r) => costTypeLabel(r.costType) },
  { key: 'services', header: t('services'), align: 'end', render: (r) => formatMoneyAmount(r.services) },
  { key: 'goods', header: t('goods'), align: 'end', render: (r) => formatMoneyAmount(r.goods) },
  { key: 'itbis', header: 'ITBIS', render: (r) => <>{formatMoneyAmount(r.itbis)}{parts(r, ITBIS_PARTS)}</> },
  { key: 'taxes', header: t('otherTaxes'), render: (r) => <>{formatMoneyAmount(addedTaxes(r.taxes))}{parts(r, ADDED_TAXES)}</> },
  { key: 'itbisWithheld', header: doc('itbisWithheld'), align: 'end', render: (r) => formatMoneyAmount(r.itbisWithheld) },
  { key: 'isrWithheld', header: doc('isrWithheld'), align: 'end', render: (r) => formatMoneyAmount(r.isrWithheld) },
  {
    key: 'payment', header: t('payment'),
    render: (r) => <>{paymentFormLabel(r.paymentForm)}{r.paidOn && <small className={styles.detail}>{formatBusinessDate(r.paidOn)}</small>}</>,
  },
]
const EXCLUDED: readonly Column<Excluded606>[] = [
  { key: 'number', header: doc('number'), render: (e) => <Link to={`/${e.reason === 'OPENING_BALANCE' ? 'payables' : 'purchases'}/${e.purchaseId}`}>{e.number}</Link> },
  { key: 'supplier', header: doc('supplier'), render: (e) => e.supplierName },
  { key: 'date', header: doc('date'), render: (e) => formatBusinessDate(e.documentDate) },
  { key: 'total', header: doc('total'), align: 'end', render: (e) => formatMoney(e.total) },
  { key: 'reason', header: doc('reason'), render: (e) => REASON_LABELS[e.reason] },
]
const WITHHELD: readonly Column<Withheld606>[] = [
  { key: 'concept', header: doc('concept'), render: (w) => `${w.concept.startsWith('ISR') ? 'ISR' : 'ITBIS'} · ${CONCEPT_LABELS[w.concept]}` },
  { key: 'form', header: t('filedIn'), render: (w) => (w.concept.startsWith('ISR') ? 'IR-17' : 'IT-1') },
  { key: 'rate', header: t('rate'), align: 'end', render: (w) => `${trimPercent(w.rate)} %` },
  { key: 'base', header: t('base'), align: 'end', render: (w) => formatMoney(w.base) },
  { key: 'amount', header: t('withheld'), align: 'end', render: (w) => formatMoney(w.amount) },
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
        {(report) => <Report key={month} companyId={companyId} report={report} />}
      </TaxReportResult>
    </>
  )
}

function Report({ companyId, report }: { companyId: number; report: Report606 }) {
  const [fetchFile] = useLazyGetFile606Query()
  const { month, rows, totals, excluded, drafts, withheld } = report
  const problems = rows.filter((r) => r.problems.length > 0)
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
            {problems.map((r, i) => (
              <li key={i}>
                {t('problemOf', { ncf: r.ncf, name: r.supplierName, problems: r.problems.map((p) => PROBLEM_LABELS[p]).join('. ') })}{' '}
                {r.problems.includes('TAX_ID')
                  ? <Link to={`/suppliers/${r.supplierId}/edit`}>{t('completeSupplier')}</Link>
                  : <Link to={`/purchases/${r.purchaseId}`}>{t('viewReceipt')}</Link>}
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_606} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {(due) => (rows.length === 0 ? `${NO_ROWS}. ${t('zero606', { due })}` : t('fileLine', { ready, total: rows.length, due }))}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption={t('rows606')} columns={ROWS} rows={rows} rowKey={(r) => `${r.kind}${r.purchaseId}${r.number}`} />}
      {excluded.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>{t('outside606')}</h2>
          <DataTable caption={t('outside606')} columns={EXCLUDED} rows={excluded} rowKey={(e) => e.purchaseId} />
        </section>
      )}
      {withheld.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>{t('withheldMonth')}</h2>
          <DataTable caption={t('withheldMonth')} columns={WITHHELD} rows={withheld} rowKey={(w) => `${w.concept}${w.rate}`} />
        </section>
      )}
      <p className={styles.note}>
        {t('note606')}
      </p>
    </>
  )
}
