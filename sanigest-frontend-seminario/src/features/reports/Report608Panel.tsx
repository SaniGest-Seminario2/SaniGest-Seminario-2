import { Link } from 'react-router'
import { SERIES_LABELS, VOID_TYPE_LABELS } from '@/features/fiscal-sequences/types'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { Alert, Badge, DataTable, type Column } from '@/shared/ui'
import { useGetReport608Query, useLazyGetFile608Query } from './api/salesTaxReportsApi'
import type { Range608, Report608 } from './model/salesTaxReports'
import { FilingPanel } from './FilingPanel'
import { useReportMonth } from './model/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'

export const REPORT_608 = '608'
export const MAX_RECORDS_608 = 4999
const SEQUENCES_PATH = '/team/receipts'
const NCF_DIGITS = 8

const ncf = (series: string, number: number) => `${series}${String(number).padStart(NCF_DIGITS, '0')}`

const COLUMNS: readonly Column<Range608>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (r) => (
      <>
        {ncf(r.series, r.from)}{r.to !== r.from && ` a ${ncf(r.series, r.to)}`}
        <small className={styles.detail}>{SERIES_LABELS[r.series]}</small>
      </>
    ),
  },
  { key: 'count', header: 'Cantidad', render: (r) => (r.to - r.from + 1).toLocaleString('es-DO') },
  { key: 'date', header: 'Anulado el', render: (r) => formatBusinessDate(r.voidedOn) },
  { key: 'type', header: 'Tipo de anulación', render: (r) => (r.dgiiType ? VOID_TYPE_LABELS[r.dgiiType] : <Badge tone="warning">Sin tipo: no va en el archivo</Badge>) },
  { key: 'reason', header: 'Motivo', render: (r) => r.reason },
]

/** Requiere también `INVOICES_READ` y `PAYMENTS_READ`. */
export function Report608Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const query = useGetReport608Query({ companyId, month }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <MonthPicker month={month} onChange={selectMonth} />
      <FilingPanel key={month} companyId={companyId} month={month} form="608" />
      <TaxReportResult format={REPORT_608} query={query}>
        {(report) => <Report key={month} companyId={companyId} report={report} />}
      </TaxReportResult>
    </>
  )
}

function Report({ companyId, report }: { companyId: number; report: Report608 }) {
  const [fetchFile] = useLazyGetFile608Query()
  const { month, ranges, records } = report
  const untyped = ranges.some((r) => r.dgiiType === null)
  const tooMany = records > MAX_RECORDS_608
  return (
    <>
      <MissingTaxId taxId={report.taxId} />
      {untyped && (
        <Alert variant="error" title="Hay anulaciones sin tipo">
          No tienen el tipo de anulación que pide la DGII y no salen en el archivo. Agrégalas a mano.
        </Alert>
      )}
      {tooMany && (
        <Alert variant="error" title="Son demasiados números para un archivo">
          La DGII admite {MAX_RECORDS_608.toLocaleString('es-DO')} por envío y este mes hay {records.toLocaleString('es-DO')}. Consulta con tu contador
          cómo reportarlos.
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_608} taxId={report.taxId} ready={tooMany ? 0 : records} fetchFile={fetchFile}>
        {ranges.length === 0
          ? 'No anulaste comprobantes tradicionales este mes. Decláralo en cero en la Oficina Virtual'
          : `${records.toLocaleString('es-DO')} ${records === 1 ? 'número va' : 'números van'} en el archivo, que se sube en la Oficina Virtual`}
      </TaxReportFilePanel>
      {ranges.length > 0 && <DataTable caption="Comprobantes del 608" columns={COLUMNS} rows={ranges} rowKey={(r) => r.id} />}
      <p className={styles.note}>
        Son los números que anulaste sin usar en <Link to={SEQUENCES_PATH}>Comprobantes fiscales</Link>, con la fecha en que lo hiciste. Los electrónicos se comunican
        directamente a la DGII. Una factura emitida no se anula: se corrige con una nota de crédito, que va en el 607.
      </p>
    </>
  )
}
