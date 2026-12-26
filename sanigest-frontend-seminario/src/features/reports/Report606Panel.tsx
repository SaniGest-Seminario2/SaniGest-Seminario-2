import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { CONCEPT_LABELS } from '@/features/shared-ledger/model/withholding'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { featureFlags } from '@/shared/config/env'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso, trimPercent } from '@/shared/lib/businessDate'
import { downloadFile } from '@/shared/lib/download'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Alert, Badge, Button, DataTable, Panel, SelectField, Spinner, type Column } from '@/shared/ui'
import { useGetReport606Query, useLazyGetFile606Query } from './api/report606Api'
import { monthLabel } from './model/monthClosing'
import {
  costTypeLabel, defaultMonth, dueDate606, offeredMonths, paymentFormLabel, PROBLEM_LABELS, REASON_LABELS, type Excluded606,
  type Report606, type Row606, type Withheld606,
} from './model/report606'
import { useReportsAccess } from './model/reportsAccess'
import styles from './Reports.module.css'

export const REPORT_606 = '606'
export const DOWNLOAD_606 = 'Descargar TXT'
export const NO_ROWS = 'No hay comprobantes que enviar este mes'

const KIND_LABELS = { NOTE: 'Nota del proveedor', WITHHOLDING: 'De otro mes: se reenvía por la retención' } as const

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
  { key: 'services', header: 'Servicios', render: (r) => formatMoneyAmount(r.services) },
  { key: 'goods', header: 'Bienes', render: (r) => formatMoneyAmount(r.goods) },
  { key: 'itbis', header: 'ITBIS', render: (r) => formatMoneyAmount(r.itbis) },
  { key: 'itbisWithheld', header: 'ITBIS retenido', render: (r) => formatMoneyAmount(r.itbisWithheld) },
  { key: 'isrWithheld', header: 'ISR retenido', render: (r) => formatMoneyAmount(r.isrWithheld) },
  {
    key: 'payment', header: 'Pago',
    render: (r) => <>{paymentFormLabel(r.paymentForm)}{r.paidOn && <small className={styles.detail}>{formatBusinessDate(r.paidOn)}</small>}</>,
  },
]
const EXCLUDED: readonly Column<Excluded606>[] = [
  { key: 'number', header: 'Número', render: (e) => <Link to={`/purchases/${e.purchaseId}`}>{e.number}</Link> },
  { key: 'supplier', header: 'Proveedor', render: (e) => e.supplierName },
  { key: 'date', header: 'Fecha', render: (e) => formatBusinessDate(e.documentDate) },
  { key: 'total', header: 'Total', render: (e) => formatMoney(e.total) },
  { key: 'reason', header: 'Motivo', render: (e) => REASON_LABELS[e.reason] },
]
const WITHHELD: readonly Column<Withheld606>[] = [
  { key: 'concept', header: 'Concepto', render: (w) => `${w.concept.startsWith('ISR') ? 'ISR' : 'ITBIS'} · ${CONCEPT_LABELS[w.concept]}` },
  { key: 'form', header: 'Se declara en', render: (w) => (w.concept.startsWith('ISR') ? 'IR-17' : 'IT-1') },
  { key: 'rate', header: 'Tasa', render: (w) => `${trimPercent(w.rate)} %` },
  { key: 'base', header: 'Base', render: (w) => formatMoney(w.base) },
  { key: 'amount', header: 'Retenido', render: (w) => formatMoney(w.amount) },
]

/** Requiere también `PURCHASES_READ` y `EXPENSES_READ`; descargar, `REPORTS_EXPORT`. El mes va en la URL: se vuelve a él tras corregir. */
export function Report606Panel({ companyId }: { companyId: number }) {
  const [search, setSearch] = useSearchParams()
  const today = todayIso()
  const months = offeredMonths(today)
  const requested = search.get('month')
  const month = requested && months.includes(requested) ? requested : defaultMonth(today)
  const { currentData, error, isFetching, refetch } = useGetReport606Query({ companyId, month }, { refetchOnMountOrArgChange: true })

  const select = (value: string) => setSearch((params) => {
    params.set('month', value)
    return params
  }, { replace: true })
  return (
    <>
      <div className={styles.month}>
        <SelectField label="Mes" options={months.map((value) => ({ value, label: monthLabel(value) }))} value={month}
          onChange={(e) => select(e.target.value)} />
      </div>
      {error && !isFetching
        ? (
          <Alert variant="error" title="No se pudo cargar el 606">
            <p>{getErrorMessage(error)}</p>
            <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
          </Alert>
        )
        : !currentData || isFetching ? <Spinner /> : <Report key={month} companyId={companyId} report={currentData} />}
    </>
  )
}

function Report({ companyId, report }: { companyId: number; report: Report606 }) {
  const { canExport } = useReportsAccess()
  const [fetchFile] = useLazyGetFile606Query()
  const [failure, setFailure] = useState<string | null>(null)
  const { month, rows, totals, excluded, drafts, withheld } = report
  const [download, downloading] = useSingleSubmit(async (month: string) => {
    setFailure(null)
    const { data, error } = await fetchFile({ companyId, month })
    if (data) downloadFile(data.fileName, new Blob([data.content], { type: 'text/plain' }))
    else setFailure(getErrorMessage(error))
  })
  const problems = rows.filter((r) => r.problems.length > 0)
  const ready = rows.length - problems.length
  return (
    <>
      <Indicators items={[
        { label: 'Facturado sin ITBIS', value: formatMoney(totals.invoiced) }, { label: 'ITBIS facturado', value: formatMoney(totals.itbis) },
        { label: 'ITBIS retenido', value: formatMoney(totals.itbisWithheld) }, { label: 'ISR retenido', value: formatMoney(totals.isrWithheld) },
      ]} />
      {report.taxId === null && (
        <Alert variant="error" title="Falta el RNC de la empresa">
          El archivo lleva el RNC o la cédula de quien declara. <Link to="/team/company">Complétalo en los datos de la empresa</Link>.
        </Alert>
      )}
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
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>606 de {monthLabel(month)}</h2>
          {featureFlags.mockReports && <Badge tone="info">Datos de prueba</Badge>}
          {canExport && ready > 0 && report.taxId !== null && (
            <Button onClick={() => void download(month)} loading={downloading} loadingText="Preparando…">{DOWNLOAD_606}</Button>
          )}
        </div>
        {failure && <Alert variant="error">{failure}</Alert>}
        <p className={styles.note}>
          {rows.length === 0
            ? `${NO_ROWS}. Si no hubo compras ni gastos, decláralo en cero en la Oficina Virtual`
            : `${ready} de ${rows.length} registros van en el archivo, que se sube en la Oficina Virtual`}
          {' '}a más tardar el {formatBusinessDate(dueDate606(month))}.
        </p>
      </Panel>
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
        Los totales incluyen lo que no va en el archivo. Las notas de crédito restan, y los comprobantes de otro mes solo cuentan en lo retenido. El archivo deja en
        blanco lo que SaniGest no registra: propina legal, impuesto selectivo, otros impuestos o tasas, e ITBIS proporcional o llevado
        al costo. Si alguna factura los tiene, complétalos antes de enviar.
      </p>
    </>
  )
}
