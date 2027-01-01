import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { Column } from '@/components/ui'
import { ONLY_WITHHOLDING } from '@/constants/sharedLedger'
import { hasWithheld } from '@/services/shared-ledger/withholding'
import { PAYMENT_METHOD_LABELS, type LedgerPayment } from '@/types/sharedLedger'
import styles from './Ledger.module.css'

const t = translator('ledger')
const doc = translator('documents')

/** Columns of a list of collections or payments; what was withheld, only if one of them withheld something. */
export const paymentColumns = (numberHeader: string, payments: readonly LedgerPayment[]): Column<LedgerPayment>[] => [
  { key: 'number', header: numberHeader, render: (payment) => <span className={styles.nowrap}>{payment.number}</span> },
  { key: 'date', header: doc('date'), render: (payment) => <span className={styles.nowrap}>{formatBusinessDate(payment.paymentDate)}</span> },
  { key: 'method', header: doc('methodLabel'), render: (payment) => <span className={styles.nowrap}>{payment.method ? PAYMENT_METHOD_LABELS[payment.method] : ONLY_WITHHOLDING}</span> },
  { key: 'reference', header: doc('reference'), render: (payment) => payment.reference ?? '—' },
  { key: 'amount', header: t('amount'), align: 'end', render: (payment) => formatMoney(payment.amount) },
  ...(payments.some(hasWithheld) ? ([
    { key: 'isr', header: doc('isrWithheld'), align: 'end', render: (payment: LedgerPayment) => formatMoney(payment.isrWithheld) },
    { key: 'itbis', header: doc('itbisWithheld'), align: 'end', render: (payment: LedgerPayment) => formatMoney(payment.itbisWithheld) },
    { key: 'net', header: t('netMoney'), align: 'end', render: (payment: LedgerPayment) => formatMoney(payment.net) },
  ] satisfies Column<LedgerPayment>[]) : []),
  { key: 'createdBy', header: doc('recordedBy'), render: (payment) => payment.createdBy },
]
