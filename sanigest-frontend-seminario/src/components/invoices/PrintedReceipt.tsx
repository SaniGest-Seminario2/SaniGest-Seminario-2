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
export function PrintedReceipt({ invoice: i, cash, width, ref }: { invoice: InvoiceDetail; cash?: CashGiven; width: PaperWidth; ref: React.Ref<HTMLElement> }) {
  const address = [i.issuer?.address, i.issuer?.municipality, i.issuer?.province].filter(Boolean).join(', ')
  const rows = [
    ...(toCents(i.totals.discount) > 0n ? [{ label: 'Descuento', amount: i.totals.discount }] : []),
    ...taxBreakdown(i.lines, doc), { label: 'ITBIS', amount: i.totals.itbis },
    ...usedTaxes(i.taxes).map(({ name }) => ({ label: doc(`tax_${name}`), amount: i.taxes[name] })),
  ]
  return (
    <article ref={ref} className={styles.receipt} style={{ width: `${width}mm` }} aria-label="Recibo">
      <header>
        {i.issuerName && <strong>{i.issuerName}</strong>}
        {i.issuer?.legalName && i.issuer.legalName !== i.issuerName && <span>{i.issuer.legalName}</span>}
        {i.issuerTaxId && <span>{taxIdLabel(i.issuerTaxId)} {formatTaxId(i.issuerTaxId)}</span>}
        {address && <span>{address}</span>}
        <strong>{documentTitle(i)}</strong>
      </header>
      {i.electronic?.simulated && <p className={styles.simulated}>{doc('testInvoice')}</p>}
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
            <div><span>{formatQuantity(l.quantity)} × {formatMoneyAmount(l.unitPrice)} · ITBIS {itbisLabel(l, doc)}</span><span>{formatMoneyAmount(l.subtotal)}</span></div>
          </li>
        ))}
      </ul>
      <dl>
        {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoneyAmount(amount)}</dd></div>)}
        <div className={styles.total}><dt>Total RD$</dt><dd>{formatMoneyAmount(i.totals.total)}</dd></div>
        <div><dt>Pago</dt><dd>{i.paymentMethod ? doc(`method_${i.paymentMethod}`) : doc(`condition_${i.paymentCondition}`)}</dd></div>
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
