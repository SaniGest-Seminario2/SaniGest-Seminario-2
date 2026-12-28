import { Link } from 'react-router'
import { INCOME_TYPE_LABELS } from '@/features/invoices/model/types'
import { addedTaxes, usedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { Indicators } from '@/shared/components/Indicators'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Alert, Badge, DataTable, Panel, type Column } from '@/shared/ui'
import { useGetReport607Query, useLazyGetFile607Query } from './api/salesTaxReportsApi'
import { PAYMENT_FORM_LABELS, PROBLEM_607_LABELS, usedPaymentForms, type Report607, type Row607 } from './model/salesTaxReports'
import { FilingPanel } from './FilingPanel'
import { useReportMonth } from './model/useReportMonth'
import styles from './Reports.module.css'
import { MissingTaxId, MonthPicker, TaxReportFilePanel, TaxReportResult } from './TaxReport'

export const REPORT_607 = '607'
export const CONSUMER_SUMMARY = 'Resumen General de Facturas de Consumo'
export const ONLY_CONSUMER = 'Marcar sólo si remitirá Factura(s) de Consumo menores de RD$250,000.00'

const KIND_LABELS = { CREDIT_NOTE: 'Nota de crédito', WITHHOLDING: 'De otro mes: se reenvía por la retención' } as const

const ROWS: readonly Column<Row607>[] = [
  {
    key: 'ncf', header: 'NCF',
    render: (r) => (
      <>
        <Link to={`/invoices/${r.invoiceId}`}>{r.ncf}</Link>
        {r.kind !== 'INVOICE' && <small className={styles.detail}>{KIND_LABELS[r.kind]}</small>}
        {r.modifiedNcf && <small className={styles.detail}>Modifica {r.modifiedNcf}</small>}
        {r.problems.length > 0 && <Badge tone="warning">No va en el archivo</Badge>}
      </>
    ),
  },
  { key: 'customer', header: 'Cliente', render: (r) => <>{r.customerName}<small className={styles.detail}>{r.taxId ?? 'Sin RNC ni cédula'}</small></> },
  { key: 'date', header: 'Fecha', render: (r) => formatBusinessDate(r.issueDate) },
  {
    key: 'amount', header: 'Monto sin ITBIS',
    render: (r) => <>{formatMoneyAmount(r.amount)}{r.incomeType !== 'OPERATIONS' && <small className={styles.detail}>{INCOME_TYPE_LABELS[r.incomeType]}</small>}</>,
  },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (r) => formatMoneyAmount(r.itbis) },
  { key: 'itbisWithheld', header: 'ITBIS retenido', align: 'end', render: (r) => formatMoneyAmount(r.itbisWithheld) },
  {
    key: 'isrWithheld', header: 'ISR retenido',
    render: (r) => <>{formatMoneyAmount(r.isrWithheld)}{r.withheldOn && <small className={styles.detail}>{formatBusinessDate(r.withheldOn)}</small>}</>,
  },
  {
    key: 'taxes', header: 'Otros impuestos y propina',
    render: (r) => (
      <>
        {formatMoneyAmount(addedTaxes(r.taxes))}
        {usedTaxes(r.taxes).map((t) => <small key={t.name} className={styles.detail}>{t.short}: {formatMoneyAmount(r.taxes[t.name])}</small>)}
      </>
    ),
  },
  {
    key: 'payment', header: 'Forma de pago',
    render: (r) => usedPaymentForms(r.paymentForms).map((form) => (
      <div key={form}>{PAYMENT_FORM_LABELS[form]}<small className={styles.detail}>{formatMoneyAmount(r.paymentForms[form])}</small></div>
    )),
  },
]

/** Requiere también `INVOICES_READ` y `PAYMENTS_READ`. */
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

function whatToSend(rows: number, ready: number, consumer: number, electronic: number): string {
  if (ready > 0) return `${ready} de ${rows} registros van en el archivo, que se sube en la Oficina Virtual`
  if (consumer > 0) return `No hay archivo que subir: en la Oficina Virtual elige “${ONLY_CONSUMER}” y completa el resumen,`
  if (rows > 0) return 'Ningún registro puede ir en el archivo'
  return electronic > 0
    ? 'Este mes solo hay comprobantes electrónicos, que no van en el 607. Si la Oficina Virtual te lo pide, decláralo en cero'
    : 'No hay ventas que enviar este mes. Decláralo en cero en la Oficina Virtual'
}

function Report({ companyId, report }: { companyId: number; report: Report607 }) {
  const [fetchFile] = useLazyGetFile607Query()
  const { month, rows, totals, consumer, electronic, drafts, withheld } = report
  const problems = rows.filter((r) => r.problems.length > 0)
  const ready = rows.length - problems.length
  return (
    <>
      <Indicators items={[
        { label: 'Facturado sin ITBIS', value: formatMoney(totals.invoiced) }, { label: 'ITBIS facturado', value: formatMoney(totals.itbis) },
        ...usedTaxes(totals.taxes).map(({ name, label }) => ({ label, value: formatMoney(totals.taxes[name]) })),
        { label: 'ITBIS que te retuvieron', value: formatMoney(totals.itbisWithheld) },
        { label: 'ISR que te retuvieron', value: formatMoney(totals.isrWithheld) },
      ]} />
      <MissingTaxId taxId={report.taxId} />
      {drafts > 0 && (
        <Alert>
          {drafts === 1 ? 'Hay un borrador con fecha de este mes que no se incluye' : `Hay ${drafts} borradores con fecha de este mes que no se incluyen`}
          {' '}hasta emitirlo{drafts === 1 ? '' : 's'}. <Link to="/invoices">Ver facturas</Link>
        </Alert>
      )}
      {electronic > 0 && (
        <Alert>
          {electronic === 1 ? 'Hay un comprobante electrónico' : `Hay ${electronic} comprobantes electrónicos`} de este mes fuera del 607: la DGII ya
          {electronic === 1 ? ' lo tiene' : ' los tiene'}.
        </Alert>
      )}
      {problems.length > 0 && (
        <Alert variant="error" title={problems.length === 1 ? 'Un comprobante no irá en el archivo' : `${problems.length} comprobantes no irán en el archivo`}>
          <p>La DGII rechazaría lo siguiente. Consúltalo con tu contador: un comprobante emitido no se edita.</p>
          <ul className={styles.problems}>
            {problems.map((r) => (
              <li key={r.ncf}>
                {r.ncf} de {r.customerName}: {r.problems.map((p) => PROBLEM_607_LABELS[p]).join('. ')}.{' '}
                <Link to={`/invoices/${r.invoiceId}`}>Ver factura</Link>
              </li>
            ))}
          </ul>
        </Alert>
      )}
      <TaxReportFilePanel companyId={companyId} month={month} format={REPORT_607} taxId={report.taxId} ready={ready} fetchFile={fetchFile}>
        {whatToSend(rows.length, ready, consumer.count, electronic)}
      </TaxReportFilePanel>
      {rows.length > 0 && <DataTable caption="Comprobantes del 607" columns={ROWS} rows={rows} rowKey={(r) => r.ncf} />}
      {consumer.count > 0 && (
        <Panel className={styles.report}>
          <div className={styles.head}><h2>{CONSUMER_SUMMARY}</h2></div>
          <p className={styles.note}>
            Las facturas de consumo menores de RD$250,000 no van en el archivo ni en los totales de arriba. Escribe estas cifras en la Oficina Virtual al
            enviarlo.
          </p>
          <div className={`${styles.scroll} ${styles.after}`}>
            <table className={styles.table}>
              <caption className="visually-hidden">{CONSUMER_SUMMARY}</caption>
              <thead><tr><th scope="col">Dato</th><th scope="col">Valor</th></tr></thead>
              <tbody>
                <tr><th scope="row">Cantidad de facturas</th><td>{consumer.count}</td></tr>
                <tr><th scope="row">Monto facturado sin ITBIS</th><td>{formatMoney(consumer.amount)}</td></tr>
                <tr><th scope="row">ITBIS facturado</th><td>{formatMoney(consumer.itbis)}</td></tr>
                {usedTaxes(consumer.taxes).map(({ name, label }) => (
                  <tr key={name}><th scope="row">{label}</th><td>{formatMoney(consumer.taxes[name])}</td></tr>
                ))}
                {usedPaymentForms(consumer.paymentForms).map((form) => (
                  <tr key={form}><th scope="row">{PAYMENT_FORM_LABELS[form]}, con ITBIS y demás impuestos</th><td>{formatMoney(consumer.paymentForms[form])}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
        </Panel>
      )}
      {(Number(withheld.itbis) > 0 || Number(withheld.isr) > 0) && (
        <p className={styles.note}>
          En total, contando comprobantes electrónicos, facturas de consumo y saldos iniciales, tus clientes te retuvieron {formatMoney(withheld.itbis)} de ITBIS y{' '}
          {formatMoney(withheld.isr)} de ISR este mes.
        </p>
      )}
      <p className={styles.note}>
        Los totales incluyen lo que no va en el archivo por un problema. Las notas de crédito restan, y las facturas de otro mes solo cuentan en lo retenido. El tipo de
        ingreso, la propina legal y los demás impuestos son los que se escribieron en cada factura. Los cobros con bonos y las permutas van en
        blanco: si tuviste alguno, complétalo en el archivo.
      </p>
    </>
  )
}
