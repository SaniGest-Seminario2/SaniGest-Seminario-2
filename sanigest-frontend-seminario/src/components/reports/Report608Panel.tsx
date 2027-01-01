import { Link } from 'react-router'
import { SERIES_LABELS, VOID_TYPE_LABELS } from '@/types/fiscalSequences'
import { StrongText } from '@/components/common/StrongText'
import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { Alert, Badge, DataTable, type Column } from '@/components/ui'
import { useGetReport608Query, useLazyGetFile608Query } from '@/apis/reports/salesTaxReportsApi'
import type { Range608, Report608 } from '@/services/reports/salesTaxReports'
import { FilingPanel } from './FilingPanel'
import { useReportMonth } from '@/hooks/reports/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'

const t = translator('reports')
const doc = translator('documents')

export const REPORT_608 = '608'
export const MAX_RECORDS_608 = 4999
const SEQUENCES_PATH = '/team/receipts'
const NCF_DIGITS = 8
const number = new Intl.NumberFormat(locale)

const formatNcf = (series: string, sequence: number) => `${series}${String(sequence).padStart(NCF_DIGITS, '0')}`

const COLUMNS: readonly Column<Range608>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (voidedRange) => (
      <>
        {voidedRange.to === voidedRange.from ? formatNcf(voidedRange.series, voidedRange.from) : t('ncfRange', { from: formatNcf(voidedRange.series, voidedRange.from), to: formatNcf(voidedRange.series, voidedRange.to) })}
        <small className={styles.detail}>{SERIES_LABELS[voidedRange.series]}</small>
      </>
    ),
  },
  { key: 'count', header: doc('quantity'), render: (voidedRange) => number.format(voidedRange.to - voidedRange.from + 1) },
  { key: 'date', header: t('voidedOn'), render: (voidedRange) => formatBusinessDate(voidedRange.voidedOn) },
  { key: 'type', header: t('voidType'), render: (voidedRange) => (voidedRange.dgiiType ? VOID_TYPE_LABELS[voidedRange.dgiiType] : <Badge tone="warning">{t('noVoidType')}</Badge>) },
  { key: 'reason', header: doc('reason'), render: (voidedRange) => voidedRange.reason },
]

/** It also requires `INVOICES_READ` and `PAYMENTS_READ`. */
export function Report608Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const query = useGetReport608Query({ companyId, month }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <MonthPicker month={month} onChange={selectMonth} />
      <FilingPanel key={month} companyId={companyId} month={month} form="608" />
      <TaxReportResult format={REPORT_608} query={query}>
        {(report) => <Report608Content key={month} companyId={companyId} report={report} />}
      </TaxReportResult>
    </>
  )
}

function Report608Content({ companyId, report }: { companyId: number; report: Report608 }) {
  const [fetchFile] = useLazyGetFile608Query()
  const { month, ranges, records } = report
  const untyped = ranges.some((range) => range.dgiiType === null)
  const tooMany = records > MAX_RECORDS_608
  return (
    <>
      <MissingTaxId taxId={report.taxId} />
      {untyped && (
        <Alert variant="error" title={t('untypedTitle')}>
          {t('untypedText')}
        </Alert>
      )}
      {tooMany && (
        <Alert variant="error" title={t('tooManyTitle')}>
          {t('tooManyText', { max: number.format(MAX_RECORDS_608), records: number.format(records) })}
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_608} taxId={report.taxId} ready={tooMany ? 0 : records} fetchFile={fetchFile}>
        {(due) => (ranges.length === 0 ? t('nothing608', { due }) : t('numbers608', { count: records, n: number.format(records), due }))}
      </TaxReportFilePanel>
      {ranges.length > 0 && <DataTable caption={t('rows608')} columns={COLUMNS} rows={ranges} rowKey={(voidedRange) => voidedRange.id} />}
      <p className={styles.note}>
        <StrongText as={(text) => <Link to={SEQUENCES_PATH}>{text}</Link>}>{t('note608')}</StrongText>
      </p>
    </>
  )
}
