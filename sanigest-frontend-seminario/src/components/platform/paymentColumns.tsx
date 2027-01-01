import { PLAN_LABELS, type SubscriptionPaymentBody } from '@/types/subscription'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, type Column } from '@/components/ui'
import styles from './platform.module.css'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

export const PAYMENT_COLUMNS: readonly Column<SubscriptionPaymentBody>[] = [
  { key: 'date', header: doc('date'), render: (payment) => formatDateTime(payment.createdAt) },
  { key: 'plan', header: common('plan'), render: (payment) => PLAN_LABELS[payment.plan] },
  { key: 'amount', header: t('amount'), align: 'end', render: (payment) => formatMoney(payment.amount) },
  {
    key: 'result', header: t('result'), render: (payment) => (payment.approved
      ? <Badge tone="success">{t('approved')}</Badge>
      : <><Badge tone="danger">{t('declined')}</Badge>{payment.declineReason && <span className={styles.sub}>{payment.declineReason}</span>}</>),
  },
]
