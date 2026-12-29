import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, DataTable, type Column } from '@/shared/ui'
import { PAYMENT_METHOD_LABELS, type LedgerPayment } from './model/types'
import { hasWithheld } from './model/withholding'
import styles from './Ledger.module.css'
import { ONLY_WITHHOLDING } from './model/texts'

const t = translator('ledger')
const doc = translator('documents')

type Props = {
  /** "Historial de cobros" o "Historial de pagos": título y nombre de la región. */
  title: string
  /** Encabezado del número: "Recibo" o "Comprobante". */
  numberHeader: string
  payments: readonly LedgerPayment[]
  /** Sin permiso se muestra `noAccessText`, nunca el estado vacío. */
  canRead: boolean
  emptyText: string
  noAccessText?: string
}

/** Historial de cobros o de pagos de una cuenta. */
export function PaymentHistory({ title, numberHeader, payments, canRead, emptyText, noAccessText }: Props) {
  const columns: readonly Column<LedgerPayment>[] = [
    { key: 'number', header: numberHeader, render: (p) => p.number },
    { key: 'date', header: doc('date'), render: (p) => formatBusinessDate(p.paymentDate) },
    { key: 'method', header: doc('methodLabel'), render: (p) => (p.method ? PAYMENT_METHOD_LABELS[p.method] : ONLY_WITHHOLDING) },
    { key: 'reference', header: doc('reference'), render: (p) => p.reference ?? '—' },
    { key: 'amount', header: t('amount'), align: 'end', render: (p) => formatMoney(p.amount) },
    ...(payments.some(hasWithheld) ? ([
      { key: 'isr', header: doc('isrWithheld'), align: 'end', render: (p: LedgerPayment) => formatMoney(p.isrWithheld) },
      { key: 'itbis', header: doc('itbisWithheld'), align: 'end', render: (p: LedgerPayment) => formatMoney(p.itbisWithheld) },
      { key: 'net', header: t('netMoney'), align: 'end', render: (p: LedgerPayment) => formatMoney(p.net) },
    ] satisfies Column<LedgerPayment>[]) : []),
    { key: 'createdBy', header: doc('recordedBy'), render: (p) => p.createdBy },
  ]
  return (
    <div className={styles.section}>
      <h3>{title}</h3>
      {canRead
        ? <DataTable caption={title} columns={columns} rows={payments} rowKey={(p) => p.id} emptyState={<p>{emptyText}</p>} />
        : <Alert variant="info">{noAccessText}</Alert>}
    </div>
  )
}
