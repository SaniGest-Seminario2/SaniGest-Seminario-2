import type { Amounts } from '@/shared/lib/decimal'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { taxBreakdown, type TaxedLine } from './model/taxBreakdown'
import type { IssuerDetails } from './model/types'
import styles from './InvoiceDetailPage.module.css'

/** Partes que comparten la factura y la nota de crédito, según el formato impreso que exige la DGII. */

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
      {title && <p className={styles.documentTitle}>{title}</p>}
    </div>
  )
}

export function DocumentTotals({ lines, totals, totalLabel }: { lines: readonly TaxedLine[]; totals: Amounts; totalLabel: string }) {
  const rows = [
    { label: 'Subtotal bruto', amount: totals.subtotal }, { label: 'Descuento', amount: totals.discount },
    ...taxBreakdown(lines), { label: 'ITBIS', amount: totals.itbis },
  ]
  return (
    <dl className={styles.totals} aria-label="Totales">
      {rows.map(({ label, amount }) => <div key={label}><dt>{label}</dt><dd>{formatMoney(amount)}</dd></div>)}
      <div className={styles.total}><dt>{totalLabel}</dt><dd>{formatMoney(totals.total)}</dd></div>
    </dl>
  )
}
