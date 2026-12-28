import { Link } from 'react-router'
import { advanceOf, ITBIS_PARTS } from '@/features/purchases/model/taxes'
import { ADDED_TAXES, addedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { CONCEPT_LABELS } from '@/features/shared-ledger/model/withholding'
import { Indicators } from '@/shared/components/Indicators'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Alert, Badge, DataTable, type Column } from '@/shared/ui'
import { useGetReport606Query, useLazyGetFile606Query } from './api/report606Api'
import {
  costTypeLabel, paymentFormLabel, PROBLEM_LABELS, REASON_LABELS, type Excluded606,
  type Report606, type Row606, type Withheld606,
} from './model/report606'
import { FilingPanel } from './FilingPanel'
import { useReportMonth } from './model/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'

export const REPORT_606 = '606'
export const NO_ROWS = 'No hay comprobantes que enviar este mes'

const KIND_LABELS = { NOTE: 'Nota del proveedor', WITHHOLDING: 'De otro mes: se reenvía por la retención' } as const

/** Los importes que trae la fila, uno por renglón. */
const parts = (r: Row606, names: typeof ADDED_TAXES | typeof ITBIS_PARTS) => names.filter((t) => toCents(r.taxes[t.name]) > 0n)
  .map((t) => <small key={t.name} className={styles.detail}>{t.short}: {formatMoneyAmount(r.taxes[t.name])}</small>)

const ROWS: readonly Column<Row606>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (r) => (
      <>
        <Link to={`/purchases/${r.purchaseId}`}>{r.ncf}</Link>
        {r.kind !== 'PURCHASE' && <small className={styles.detail}>{KIND_LABELS[r.kind]}</small>}
        {r.modifiedNcf && <small className={styles.detail}>Modifica {r.modifiedNcf}</small>}
        {r.problems.length > 0 && <Badge tone="warning">No va en el archivo</Badge>}
      </>
    ),
  },
  { key: 'supplier', header: 'Proveedor', render: (r) => <>{r.supplierName}<small className={styles.detail}>{r.taxId ?? 'Sin RNC'}</small></> },
  { key: 'date', header: 'Fecha', render: (r) => formatBusinessDate(r.documentDate) },
  { key: 'type', header: 'Tipo de gasto', render: (r) => costTypeLabel(r.costType) },
  { key: 'services', header: 'Servicios', align: 'end', render: (r) => formatMoneyAmount(r.services) },
  { key: 'goods', header: 'Bienes', align: 'end', render: (r) => formatMoneyAmount(r.goods) },
  { key: 'itbis', header: 'ITBIS', render: (r) => <>{formatMoneyAmount(r.itbis)}{parts(r, ITBIS_PARTS)}</> },
  { key: 'taxes', header: 'Otros impuestos y propina', render: (r) => <>{formatMoneyAmount(addedTaxes(r.taxes))}{parts(r, ADDED_TAXES)}</> },
  { key: 'itbisWithheld', header: 'ITBIS retenido', align: 'end', render: (r) => formatMoneyAmount(r.itbisWithheld) },
  { key: 'isrWithheld', header: 'ISR retenido', align: 'end', render: (r) => formatMoneyAmount(r.isrWithheld) },
  {
    key: 'payment', header: 'Pago',
    render: (r) => <>{paymentFormLabel(r.paymentForm)}{r.paidOn && <small className={styles.detail}>{formatBusinessDate(r.paidOn)}</small>}</>,
  },
]
const EXCLUDED: readonly Column<Excluded606>[] = [
  { key: 'number', header: 'Número', render: (e) => <Link to={`/${e.reason === 'OPENING_BALANCE' ? 'payables' : 'purchases'}/${e.purchaseId}`}>{e.number}</Link> },
  { key: 'supplier', header: 'Proveedor', render: (e) => e.supplierName },
  { key: 'date', header: 'Fecha', render: (e) => formatBusinessDate(e.documentDate) },
  { key: 'total', header: 'Total', align: 'end', render: (e) => formatMoney(e.total) },
  { key: 'reason', header: 'Motivo', render: (e) => REASON_LABELS[e.reason] },
]
const WITHHELD: readonly Column<Withheld606>[] = [
  { key: 'concept', header: 'Concepto', render: (w) => `${w.concept.startsWith('ISR') ? 'ISR' : 'ITBIS'} · ${CONCEPT_LABELS[w.concept]}` },
  { key: 'form', header: 'Se declara en', render: (w) => (w.concept.startsWith('ISR') ? 'IR-17' : 'IT-1') },
  { key: 'rate', header: 'Tasa', align: 'end', render: (w) => `${trimPercent(w.rate)} %` },
  { key: 'base', header: 'Base', align: 'end', render: (w) => formatMoney(w.base) },
  { key: 'amount', header: 'Retenido', align: 'end', render: (w) => formatMoney(w.amount) },
]

/** Requiere también `PURCHASES_READ` y `EXPENSES_READ`. */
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
  // Un mes puede ser negativo si solo tiene notas de crédito.
  const advance = advanceOf(totals.itbis, totals.taxes)
  return (
    <>
      <Indicators items={[
        { label: 'Facturado sin ITBIS', value: formatMoney(totals.invoiced) }, { label: 'ITBIS facturado', value: formatMoney(totals.itbis) },
        ...(advance === totals.itbis ? [] : [{ label: 'ITBIS por adelantar', value: formatMoney(advance) }]),
        { label: 'ITBIS retenido', value: formatMoney(totals.itbisWithheld) }, { label: 'ISR retenido', value: formatMoney(totals.isrWithheld) },
      ]} />
      <MissingTaxId taxId={report.taxId} />
      {drafts > 0 && (
        <Alert>
          {drafts === 1 ? 'Hay un borrador con fecha de este mes que no se incluye' : `Hay ${drafts} borradores con fecha de este mes que no se incluyen`}
          {' '}hasta registrarlo{drafts === 1 ? '' : 's'}. <Link to="/purchases">Ver compras y gastos</Link>
        </Alert>
      )}
      {problems.length > 0 && (
        <Alert variant="error" title={problems.length === 1 ? 'Un comprobante no irá en el archivo' : `${problems.length} comprobantes no irán en el archivo`}>
          <p>La DGII rechazaría lo siguiente. Corrígelo o agrégalo a mano en la Oficina Virtual.</p>
          <ul className={styles.problems}>
            {problems.map((r, i) => (
              <li key={i}>
                {r.ncf} de {r.supplierName}: {r.problems.map((p) => PROBLEM_LABELS[p]).join('. ')}.{' '}
                {r.problems.includes('TAX_ID')
                  ? <Link to={`/suppliers/${r.supplierId}/edit`}>Completar proveedor</Link>
                  : <Link to={`/purchases/${r.purchaseId}`}>Ver comprobante</Link>}
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_606} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {rows.length === 0
          ? `${NO_ROWS}. Si no hubo compras ni gastos, decláralo en cero en la Oficina Virtual`
          : `${ready} de ${rows.length} registros van en el archivo, que se sube en la Oficina Virtual`}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption="Comprobantes del 606" columns={ROWS} rows={rows} rowKey={(r) => `${r.kind}${r.purchaseId}${r.number}`} />}
      {excluded.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>Fuera del 606</h2>
          <DataTable caption="Fuera del 606" columns={EXCLUDED} rows={excluded} rowKey={(e) => e.purchaseId} />
        </section>
      )}
      {withheld.length > 0 && (
        <section className={styles.page}>
          <h2 className={styles.title}>Retenido a proveedores en el mes</h2>
          <DataTable caption="Retenido a proveedores en el mes" columns={WITHHELD} rows={withheld} rowKey={(w) => `${w.concept}${w.rate}`} />
        </section>
      )}
      <p className={styles.note}>
        Los totales incluyen lo que no va en el archivo. Las notas de crédito restan, y los comprobantes de otro mes solo cuentan en lo retenido. La nota de un
        proveedor no separa la propina legal, el selectivo ni otros impuestos: si los trae, complétalos en el archivo antes de enviarlo.
      </p>
    </>
  )
}
