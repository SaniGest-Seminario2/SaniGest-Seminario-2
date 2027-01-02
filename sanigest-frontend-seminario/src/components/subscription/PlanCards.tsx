import type { ReactNode } from 'react'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { IN_BOTH_PLANS, PLAN_EXTRAS, PLAN_LABELS, type PlanBody, type SubscriptionBody } from '@/types/subscription'
import styles from './subscription.module.css'

const t = translator('subscription')

/** What choosing a lower plan implies, before paying for it. */
function describeLimitWarning(plan: PlanBody, subscription: SubscriptionBody) {
  if (plan.code !== 'BASIC' || subscription.plan !== 'PRO') return null
  const overUsers = subscription.activeUsers > plan.maxUsers
  if (!overUsers && subscription.status !== 'TRIAL') return null
  return (
    <small>
      {subscription.status === 'TRIAL' && t('limitsFromToday')}{' '}
      {overUsers && t('overUsers', { n: subscription.activeUsers })}
    </small>
  )
}

/** Price and contents of each plan, with what can be done in `action`. */
export function PlanCards({ subscription, action }: { subscription: SubscriptionBody; action: (plan: PlanBody) => ReactNode }) {
  return (
    <>
      <p>{t('bothInclude', { features: IN_BOTH_PLANS })}</p>
      <div className={styles.plans}>
        {subscription.plans.map((plan) => (
          <article key={plan.code} className={styles.plan} aria-label={t('planName', { plan: PLAN_LABELS[plan.code] })}>
            <h4>{PLAN_LABELS[plan.code]}</h4>
            <p className={styles.price}>{formatMoney(plan.price)} <small>{t('perMonth')}</small></p>
            <ul>
              <li>{t('upToUsers', { n: plan.maxUsers })}</li>
              <li>{t('upToInvoices', { n: plan.maxInvoicesPerMonth.toLocaleString('en-US') })}</li>
              <li>{t('upToQuestions', { n: plan.assistantQuestionsPerMonth })}</li>
              {PLAN_EXTRAS[plan.code].map((extra) => <li key={extra}>{extra}</li>)}
            </ul>
            {describeLimitWarning(plan, subscription)}
            {action(plan)}
          </article>
        ))}
      </div>
    </>
  )
}
