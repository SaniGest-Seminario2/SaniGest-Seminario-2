import { PRODUCT_UNIT_LABELS } from '@/features/products/model/types'
import { usedTaxes, type AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { trimPercent } from '@/shared/lib/businessDate'
import type { Amounts } from '@/shared/lib/decimal'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { DataTable, type Column } from '@/shared/ui'
import { itbisLabel, taxBreakdown, type TaxedLine } from './model/taxBreakdown'
import type { InvoiceLine, IssuerDetails } from './model/types'
import styles from './InvoiceDetailPage.module.css'

/** Partes que comparten la factura, la nota de crédito y la cotización, según el formato impreso que exige la DGII. */

type HeaderProps = { title: string | null; name: string | null | undefined; taxId: string | null | undefined; details: Partial<IssuerDetails> | null | undefined }

/** Tipo de comprobante y empresa que lo emite, solo en el documento impreso. */
export function DocumentHeader({ title, name, taxId, details }: HeaderProps) {
  if (!name) return null
  const address = [details?.address, details?.municipality, details?.province].filter(Boolean).join(', ')
  return (
    <div className={styles.issuer} role="group" aria-label="Emisor">
      <strong>{name}</strong>
      {details?.legalName && details.legalName !== name && <span>{details.legalName}</span>}
      {taxId && <span>{taxIdLabel(taxId)} {formatTaxId(taxId)}</span>}
      {address && <span>{address}</span>}
      {details?.email && <span>{details.email}</span>}
      {title && <p className={styles.documentTitle}>{title}</p>}
    </div>
  )
}

const LINE_COLUMNS: readonly Column<InvoiceLine>[] = [
  { key: 'item', header: 'Producto o servicio', render: (l) => l.productName },
  { key: 'quantity', header: 'Cantidad', align: 'end', render: (l) => formatQuantity(l.quantity) },
  { key: 'unit', header: 'Unidad', render: (l) => (l.unit ? PRODUCT_UNIT_LABELS[l.unit] : '—') },
  { key: 'unitPrice', header: 'Precio unitario', align: 'end', render: (l) => formatMoney(l.unitPrice) },
  { key: 'discount', header: 'Descuento', align: 'end', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'rate', header: 'ITBIS', align: 'end', render: (l) => `${itbisLabel(l)} · ${formatMoney(l.itbis)}` },
  { key: 'total', header: 'Total', align: 'end', render: (l) => formatMoney(l.total) },
]

export function DocumentLines({ lines }: { lines: readonly InvoiceLine[] }) {
  return (
    <div className={styles.lines}>
      <DataTable caption="Productos y servicios" columns={LINE_COLUMNS} rows={lines} rowKey={(l) => String(lines.indexOf(l))} />
    </div>
  )
}

type TotalsProps = { lines: readonly TaxedLine[]; totals: Amounts; taxes?: AddedTaxes; totalLabel: string }

export function DocumentTotals({ lines, totals, taxes, totalLabel }: TotalsProps) {
  const rows = [
    { label: 'Subtotal bruto', amount: totals.subtotal }, { label: 'Descuento', amount: totals.discount },
    ...taxBreakdown(lines), { label: 'ITBIS', amount: totals.itbis },
    ...(taxes ? usedTaxes(taxes).map(({ name, label }) => ({ label, amount: taxes[name] })) : []),
  ]
  return (
    <dl className={styles.totals} aria-label="Totales">
      {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoney(amount)}</dd></div>)}
      <div className={styles.total}><dt>{totalLabel}</dt><dd>{formatMoney(totals.total)}</dd></div>
    </dl>
  )
}
