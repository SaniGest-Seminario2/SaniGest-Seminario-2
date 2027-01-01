import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/hooks/company/usePermission'
import { useGetInvoiceUsageQuery } from '@/apis/subscription/subscriptionApi'
import { translator } from '@/shared/i18n'
import type { SubscriptionBody } from '@/types/subscription'
import styles from './subscription.module.css'

const t = translator('subscription')

const count = new Intl.NumberFormat('en-US')

function UsageMeter({ label, used, max }: { label: string; used: number; max: number }) {
  return (
    <div className={styles.usage} data-full={used >= max || undefined}>
      <span>{label}</span>
      <strong>{t('usage', { used: count.format(used), max: count.format(max) })}</strong>
      <progress aria-label={label} value={Math.min(used, max)} max={max} />
    </div>
  )
}

/** How much has been used of what the plan includes. */
export function PlanUsage({ subscription }: { subscription: SubscriptionBody }) {
  const canReadSales = usePermission('SALES_READ')
  const { currentData: invoices } = useGetInvoiceUsageQuery(canReadSales ? subscription.companyId : skipToken,
    { refetchOnMountOrArgChange: true })
  const plan = subscription.plans.find((plan) => plan.code === subscription.plan)
  if (!plan) return null
  return (
    <div className={styles.usages}>
      <UsageMeter label={t('activeUsers')} used={subscription.activeUsers} max={plan.maxUsers} />
      {invoices && <UsageMeter label={t('invoicesThisMonth')} used={invoices.used} max={plan.maxInvoicesPerMonth} />}
      <UsageMeter label={t('questionsThisMonth')} used={subscription.assistantQuestionsUsed} max={plan.assistantQuestionsPerMonth} />
    </div>
  )
}
