import { PLAN_LABELS, type SubscriptionPaymentBody } from '@/features/subscription/model/types'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, type Column } from '@/shared/ui'
import styles from './platform.module.css'

export const PAYMENT_COLUMNS: readonly Column<SubscriptionPaymentBody>[] = [
  { key: 'date', header: 'Fecha', render: (p) => formatDateTime(p.createdAt) },
  { key: 'plan', header: 'Plan', render: (p) => PLAN_LABELS[p.plan] },
  { key: 'amount', header: 'Monto', align: 'end', render: (p) => formatMoney(p.amount) },
  {
    key: 'result', header: 'Resultado', render: (p) => (p.approved
      ? <Badge tone="success">Aprobado</Badge>
      : <><Badge tone="danger">Rechazado</Badge>{p.declineReason && <span className={styles.sub}>{p.declineReason}</span>}</>),
  },
]
