import { QRCodeSVG } from 'qrcode.react'
import { usedTaxes } from '@/services/shared-ledger/addedTaxes'
import { TAX_LANGUAGE, translatorIn } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoneyAmount } from '@/shared/lib/money'
import type { PaperWidth } from '@/shared/lib/printReceipt'
import { formatQuantity } from '@/shared/lib/quantity'
import { documentTitle } from '@/services/invoices/printedTexts'
import { itbisLabel, taxBreakdown } from '@/services/invoices/taxBreakdown'
import type { InvoiceDetail } from '@/types/invoices'
import styles from './Receipt.module.css'

/** Tax receipt: always in Spanish, in the preview too. */
const doc = translatorIn(TAX_LANGUAGE, 'documents')

/** What the customer handed over and their change. SaniGest does not store it: it only comes out on the receipt printed when selling. */
export type CashGiven = { received: string; change: string }

/** Receipt of an issued invoice, with what the DGII requires on the printed document, for thermal paper. */
export function PrintedReceipt({ invoice: receivedInvoice, cash, width, ref }: { invoice: InvoiceDetail; cash?: CashGiven; width: PaperWidth; ref: React.Ref<HTMLElement> }) {
  const address = [receivedInvoice.issuer?.address, receivedInvoice.issuer?.municipality, receivedInvoice.issuer?.province].filter(Boolean).join(', ')
  const rows = [
    ...(toCents(receivedInvoice.totals.discount) > 0n ? [{ label: 'Descuento', amount: receivedInvoice.totals.discount }] : []),
    ...taxBreakdown(receivedInvoice.lines, doc), { label: 'ITBIS', amount: receivedInvoice.totals.itbis },
    ...usedTaxes(receivedInvoice.taxes).map(({ name }) => ({ label: doc(`tax_${name}`), amount: receivedInvoice.taxes[name] })),
  ]
  return (
    <article ref={ref} className={styles.receipt} style={{ width: `${width}mm` }} aria-label="Recibo">
      <header>
        {receivedInvoice.issuerName && <strong>{receivedInvoice.issuerName}</strong>}
        {receivedInvoice.issuer?.legalName && receivedInvoice.issuer.legalName !== receivedInvoice.issuerName && <span>{receivedInvoice.issuer.legalName}</span>}
        {receivedInvoice.issuerTaxId && <span>{taxIdLabel(receivedInvoice.issuerTaxId)} {formatTaxId(receivedInvoice.issuerTaxId)}</span>}
        {address && <span>{address}</span>}
        <strong>{documentTitle(receivedInvoice)}</strong>
      </header>
      {receivedInvoice.electronic?.simulated && <p className={styles.simulated}>{doc('testInvoice')}</p>}
      <dl>
        <div><dt>{receivedInvoice.electronic ? 'e-NCF' : 'NCF'}</dt><dd>{receivedInvoice.ncf}</dd></div>
        {receivedInvoice.ncfExpiresOn && <div><dt>Válido hasta</dt><dd>{formatBusinessDate(receivedInvoice.ncfExpiresOn)}</dd></div>}
        <div><dt>Factura</dt><dd>{receivedInvoice.number}</dd></div>
        <div><dt>Fecha</dt><dd>{formatBusinessDate(receivedInvoice.issueDate)}</dd></div>
        <div><dt>Cliente</dt><dd>{receivedInvoice.customerName}</dd></div>
        {receivedInvoice.customerTaxId && <div><dt>{taxIdLabel(receivedInvoice.customerTaxId)}</dt><dd>{formatTaxId(receivedInvoice.customerTaxId)}</dd></div>}
      </dl>
      <ul>
        {receivedInvoice.lines.map((line, index) => (
          <li key={index}>
            <span>{line.productName}</span>
            <div><span>{formatQuantity(line.quantity)} × {formatMoneyAmount(line.unitPrice)} · ITBIS {itbisLabel(line, doc)}</span><span>{formatMoneyAmount(line.subtotal)}</span></div>
            {line.serials.length > 0 && <span>{doc('serialNumbers', { serials: line.serials.join(', ') })}</span>}
          </li>
        ))}
      </ul>
      <dl>
        {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoneyAmount(amount)}</dd></div>)}
        <div className={styles.total}><dt>Total RD$</dt><dd>{formatMoneyAmount(receivedInvoice.totals.total)}</dd></div>
        <div><dt>Pago</dt><dd>{receivedInvoice.paymentMethod ? doc(`method_${receivedInvoice.paymentMethod}`) : doc(`condition_${receivedInvoice.paymentCondition}`)}</dd></div>
        {receivedInvoice.dueDate && <div><dt>Vence</dt><dd>{formatBusinessDate(receivedInvoice.dueDate)}</dd></div>}
        {cash && <div><dt>Recibido</dt><dd>{formatMoneyAmount(cash.received)}</dd></div>}
        {cash && <div><dt>Cambio</dt><dd>{formatMoneyAmount(cash.change)}</dd></div>}
      </dl>
      {receivedInvoice.electronic?.qrUrl && (
        <footer>
          <QRCodeSVG value={receivedInvoice.electronic.qrUrl} size={128} marginSize={2} title="Código QR de la factura electrónica" />
          <span>Código de seguridad: {receivedInvoice.electronic.securityCode}</span>
          {receivedInvoice.electronic.signedAt && <span>Fecha de firma: {formatDateTime(receivedInvoice.electronic.signedAt)}</span>}
        </footer>
      )}
    </article>
  )
}
