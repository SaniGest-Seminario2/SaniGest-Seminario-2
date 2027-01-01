import { usedTaxes } from '@/services/shared-ledger/addedTaxes'
import type { AddedTaxes } from '@/types/sharedLedger'
import { type DocumentTranslator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { trimPercent } from '@/shared/lib/businessDate'
import type { Amounts } from '@/shared/lib/decimal'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { DataTable, type Column } from '@/components/ui'
import { ISSUER } from '@/services/invoices/printedTexts'
import { itbisLabel, taxBreakdown, type TaxedLine } from '@/services/invoices/taxBreakdown'
import type { InvoiceLine, IssuerDetails } from '@/types/invoices'
import styles from './InvoiceDetailPage.module.css'

/** Parts shared by the invoice, the credit note and the quote, according to the printed format the DGII requires. */

type HeaderProps = { title: string | null; name: string | null | undefined; taxId: string | null | undefined; details: Partial<IssuerDetails> | null | undefined }

/** Type of receipt and company that issues it, only on the printed document. */
export function DocumentHeader({ title, name, taxId, details }: HeaderProps) {
  if (!name) return null
  const address = [details?.address, details?.municipality, details?.province].filter(Boolean).join(', ')
  return (
    <div className={styles.issuer} role="group" aria-label={ISSUER}>
      <strong>{name}</strong>
      {details?.legalName && details.legalName !== name && <span>{details.legalName}</span>}
      {taxId && <span>{taxIdLabel(taxId)} {formatTaxId(taxId)}</span>}
      {address && <span>{address}</span>}
      {details?.email && <span>{details.email}</span>}
      {title && <p className={styles.documentTitle}>{title}</p>}
    </div>
  )
}

/** Of an invoice or a credit note: it is printed in the language of the tax authority. */
type Printed = { taxDocument?: boolean }

type DocumentLine = Omit<InvoiceLine, 'productId'>

const lineColumns = (doc: DocumentTranslator): readonly Column<DocumentLine>[] => [
  { key: 'item', header: doc('item'), render: (l) => <>{l.productName}{l.lot && <><br /><small>{doc('lotNumber', { lot: l.lot })}</small></>}{l.serials.length > 0 && <><br /><small>{doc('serialNumbers', { serials: l.serials.join(', ') })}</small></>}</> },
  { key: 'quantity', header: doc('quantity'), align: 'end', render: (l) => formatQuantity(l.quantity) },
  { key: 'unit', header: doc('unit'), render: (l) => (l.unit ? doc(`unit_${l.unit}`) : '—') },
  { key: 'unitPrice', header: doc('unitPrice'), align: 'end', render: (l) => formatMoney(l.unitPrice) },
  { key: 'discount', header: doc('discount'), align: 'end', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'rate', header: 'ITBIS', align: 'end', render: (l) => `${itbisLabel(l, doc)} · ${formatMoney(l.itbis)}` },
  { key: 'total', header: doc('total'), align: 'end', render: (l) => formatMoney(l.total) },
]

export function DocumentLines({ lines, caption, taxDocument }: Printed & { lines: readonly DocumentLine[]; caption?: string }) {
  const doc = usePrintTranslator('documents', { taxDocument })
  return (
    <div className={styles.lines}>
      <DataTable caption={caption ?? doc('items')} columns={lineColumns(doc)} rows={lines} rowKey={(l) => String(lines.indexOf(l))} />
    </div>
  )
}

type TotalsProps = Printed & { lines: readonly TaxedLine[]; totals: Amounts; taxes?: AddedTaxes; totalLabel: string }

export function DocumentTotals({ lines, totals, taxes, totalLabel, taxDocument }: TotalsProps) {
  const doc = usePrintTranslator('documents', { taxDocument })
  const rows = [
    { label: doc('grossSubtotal'), amount: totals.subtotal }, { label: doc('discount'), amount: totals.discount },
    ...taxBreakdown(lines, doc), { label: 'ITBIS', amount: totals.itbis },
    ...(taxes ? usedTaxes(taxes).map(({ name }) => ({ label: doc(`tax_${name}`), amount: taxes[name] })) : []),
  ]
  return (
    <dl className={styles.totals} aria-label={doc('totals')}>
      {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoney(amount)}</dd></div>)}
      <div className={styles.total}><dt>{totalLabel}</dt><dd>{formatMoney(totals.total)}</dd></div>
    </dl>
  )
}
