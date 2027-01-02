import { Alert, DataTable } from '@/components/ui'
import type { LedgerPayment } from '@/types/sharedLedger'
import styles from './Ledger.module.css'
import { paymentColumns } from './paymentColumns'

type Props = {
  /** "Historial de cobros" or "Historial de pagos": title and name of the region. */
  title: string
  /** Header of the number: "Recibo" or "Comprobante". */
  numberHeader: string
  payments: readonly LedgerPayment[]
  /** Without the permission `noAccessText` is shown, never the empty state. */
  canRead: boolean
  emptyText: string
  noAccessText?: string
}

/** History of an account's collections or payments. */
export function PaymentHistory({ title, numberHeader, payments, canRead, emptyText, noAccessText }: Props) {
  return (
    <div className={styles.section}>
      <h3>{title}</h3>
      {canRead
        ? <DataTable caption={title} columns={paymentColumns(numberHeader, payments)} rows={payments} rowKey={(payment) => payment.id} emptyState={<p>{emptyText}</p>} />
        : <Alert variant="info">{noAccessText}</Alert>}
    </div>
  )
}
