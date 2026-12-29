import { PLAN_LABELS, type SubscriptionPaymentBody } from '@/features/subscription/model/types'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, type Column } from '@/shared/ui'
import styles from './platform.module.css'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

export const PAYMENT_COLUMNS: readonly Column<SubscriptionPaymentBody>[] = [
  { key: 'date', header: doc('date'), render: (p) => formatDateTime(p.createdAt) },
  { key: 'plan', header: common('plan'), render: (p) => PLAN_LABELS[p.plan] },
  { key: 'amount', header: t('amount'), align: 'end', render: (p) => formatMoney(p.amount) },
  {
    key: 'result', header: t('result'), render: (p) => (p.approved
      ? <Badge tone="success">{t('approved')}</Badge>
      : <><Badge tone="danger">{t('declined')}</Badge>{p.declineReason && <span className={styles.sub}>{p.declineReason}</span>}</>),
  },
]
