import { QRCodeSVG } from 'qrcode.react'
import { useRef, useState } from 'react'
import { PAYMENT_METHOD_LABELS } from '@/features/shared-ledger/model/types'
import { usedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoneyAmount } from '@/shared/lib/money'
import { PAPER_WIDTHS, printReceipt, type PaperWidth } from '@/shared/lib/printReceipt'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, SelectField } from '@/shared/ui'
import { useGetInvoiceQuery } from './api/invoicesApi'
import { NO_FISCAL_VALUE } from './ElectronicSection'
import { itbisLabel, taxBreakdown } from './model/taxBreakdown'
import { DOCUMENT_TITLES, isWaiting, PAYMENT_CONDITION_LABELS, POLL_MS, type InvoiceDetail } from './model/types'
import styles from './Receipt.module.css'

export const RECEIPT_TITLE = 'Imprimir recibo'
export const WAITING_SEAL = 'Falta el código QR de la DGII. Llega en unos segundos: espera a verlo en el recibo antes de imprimir.'
export const REJECTED_RECEIPT = 'La DGII rechazó esta factura: no tiene validez fiscal. Corrígela y reenvíala antes de entregar el recibo.'
const WIDTH_KEY = 'sanigest.receipt-width'

/** Lo que entregó el cliente y su cambio. SaniGest no lo guarda: solo sale en el recibo impreso al vender. */
export type CashGiven = { received: string; change: string }

function readWidth(): PaperWidth {
  try {
    return PAPER_WIDTHS.find((w) => String(w) === localStorage.getItem(WIDTH_KEY)) ?? PAPER_WIDTHS[0]
  } catch {
    return PAPER_WIDTHS[0]
  }
}

/** Recibo de una factura emitida, con lo que la DGII exige en el documento impreso, para papel térmico. */
function Receipt({ invoice: i, cash, width, ref }: { invoice: InvoiceDetail; cash?: CashGiven; width: PaperWidth; ref: React.Ref<HTMLElement> }) {
  const address = [i.issuer?.address, i.issuer?.municipality, i.issuer?.province].filter(Boolean).join(', ')
  const rows = [
    ...(toCents(i.totals.discount) > 0n ? [{ label: 'Descuento', amount: i.totals.discount }] : []),
    ...taxBreakdown(i.lines), { label: 'ITBIS', amount: i.totals.itbis },
    ...usedTaxes(i.taxes).map(({ name, label }) => ({ label, amount: i.taxes[name] })),
  ]
  return (
    <article ref={ref} className={styles.receipt} style={{ width: `${width}mm` }} aria-label="Recibo">
      <header>
        {i.issuerName && <strong>{i.issuerName}</strong>}
        {i.issuer?.legalName && i.issuer.legalName !== i.issuerName && <span>{i.issuer.legalName}</span>}
        {i.issuerTaxId && <span>{taxIdLabel(i.issuerTaxId)} {formatTaxId(i.issuerTaxId)}</span>}
        {address && <span>{address}</span>}
        <strong>{DOCUMENT_TITLES[i.receiptType]}{i.electronic ? ' Electrónica' : ''}</strong>
      </header>
      {i.electronic?.simulated && <p className={styles.simulated}>{NO_FISCAL_VALUE}</p>}
      <dl>
        <div><dt>{i.electronic ? 'e-NCF' : 'NCF'}</dt><dd>{i.ncf}</dd></div>
        {i.ncfExpiresOn && <div><dt>Válido hasta</dt><dd>{formatBusinessDate(i.ncfExpiresOn)}</dd></div>}
        <div><dt>Factura</dt><dd>{i.number}</dd></div>
        <div><dt>Fecha</dt><dd>{formatBusinessDate(i.issueDate)}</dd></div>
        <div><dt>Cliente</dt><dd>{i.customerName}</dd></div>
        {i.customerTaxId && <div><dt>{taxIdLabel(i.customerTaxId)}</dt><dd>{formatTaxId(i.customerTaxId)}</dd></div>}
      </dl>
      <ul>
        {i.lines.map((l, index) => (
          <li key={index}>
            <span>{l.productName}</span>
            <div><span>{formatQuantity(l.quantity)} × {formatMoneyAmount(l.unitPrice)} · ITBIS {itbisLabel(l)}</span><span>{formatMoneyAmount(l.subtotal)}</span></div>
          </li>
        ))}
      </ul>
      <dl>
        {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoneyAmount(amount)}</dd></div>)}
        <div className={styles.total}><dt>Total RD$</dt><dd>{formatMoneyAmount(i.totals.total)}</dd></div>
        <div><dt>Pago</dt><dd>{i.paymentMethod ? PAYMENT_METHOD_LABELS[i.paymentMethod] : PAYMENT_CONDITION_LABELS[i.paymentCondition]}</dd></div>
        {i.dueDate && <div><dt>Vence</dt><dd>{formatBusinessDate(i.dueDate)}</dd></div>}
        {cash && <div><dt>Recibido</dt><dd>{formatMoneyAmount(cash.received)}</dd></div>}
        {cash && <div><dt>Cambio</dt><dd>{formatMoneyAmount(cash.change)}</dd></div>}
      </dl>
      {i.electronic?.qrUrl && (
        <footer>
          <QRCodeSVG value={i.electronic.qrUrl} size={128} marginSize={2} title="Código QR de la factura electrónica" />
          <span>Código de seguridad: {i.electronic.securityCode}</span>
          {i.electronic.signedAt && <span>Fecha de firma: {formatDateTime(i.electronic.signedAt)}</span>}
        </footer>
      )}
    </article>
  )
}

/** El recibo a la vista, con el ancho del papel (se recuerda en este navegador) y el botón de imprimir. */
export function ReceiptPrinter({ invoice: initial, cash }: { invoice: InvoiceDetail; cash?: CashGiven }) {
  const [width, setWidth] = useState(readWidth)
  const paper = useRef<HTMLElement>(null)
  const { data } = useGetInvoiceQuery({ companyId: initial.companyId, id: initial.id })
  const invoice = data ?? initial
  const { electronic } = invoice
  // La firma y la respuesta de la DGII llegan en segundo plano.
  useGetInvoiceQuery({ companyId: initial.companyId, id: initial.id }, { pollingInterval: electronic && isWaiting(electronic) ? POLL_MS : 0 })
  const rejected = electronic?.status === 'REJECTED'
  return (
    <div className={styles.printer}>
      {rejected && <Alert variant="error">{REJECTED_RECEIPT}</Alert>}
      {electronic && !rejected && !electronic.qrUrl && <Alert>{WAITING_SEAL}</Alert>}
      <div className={styles.preview}><Receipt ref={paper} invoice={invoice} cash={cash} width={width} /></div>
      <SelectField label="Ancho del papel" value={String(width)} options={PAPER_WIDTHS.map((w) => ({ value: String(w), label: `${w} mm` }))}
        onChange={(event) => {
          const next = PAPER_WIDTHS.find((w) => String(w) === event.target.value) ?? PAPER_WIDTHS[0]
          setWidth(next)
          try {
            localStorage.setItem(WIDTH_KEY, String(next))
          } catch {
            // Sin almacenamiento, vale para esta vez.
          }
        }} />
      <Actions><Button variant="secondary" disabled={rejected} onClick={() => printReceipt(paper.current, width)}>{RECEIPT_TITLE}</Button></Actions>
    </div>
  )
}

export function ReceiptModal({ open, invoice, onClose }: { open: boolean; invoice: InvoiceDetail; onClose: () => void }) {
  return <Modal open={open} title="Recibo" onClose={onClose}><ReceiptPrinter invoice={invoice} /></Modal>
}
