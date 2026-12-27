import type { ReactNode } from 'react'
import { formatMoney } from '@/shared/lib/money'
import { IN_BOTH_PLANS, PLAN_EXTRAS, PLAN_LABELS, type PlanBody, type SubscriptionBody } from './model/types'
import styles from './subscription.module.css'

/** Qué implica elegir un plan menor, antes de pagarlo. */
function caution(plan: PlanBody, subscription: SubscriptionBody) {
  if (plan.code !== 'BASIC' || subscription.plan !== 'PRO') return null
  const overUsers = subscription.activeUsers > plan.maxUsers
  if (!overUsers && subscription.status !== 'TRIAL') return null
  return (
    <small>
      {subscription.status === 'TRIAL' && 'Si lo pagas durante la prueba, sus límites se aplican desde hoy. '}
      {overUsers && `Tienes ${subscription.activeUsers} usuarios sin contar a tu contador: nadie pierde el acceso, pero no podrás agregar más.`}
    </small>
  )
}

/** Precio y contenido de cada plan, con lo que se puede hacer en `action`. */
export function PlanCards({ subscription, action }: { subscription: SubscriptionBody; action: (plan: PlanBody) => ReactNode }) {
  return (
    <>
      <p>Los dos incluyen: {IN_BOTH_PLANS}.</p>
      <div className={styles.plans}>
        {subscription.plans.map((plan) => (
          <article key={plan.code} className={styles.plan} aria-label={`Plan ${PLAN_LABELS[plan.code]}`}>
            <h4>{PLAN_LABELS[plan.code]}</h4>
            <p className={styles.price}>{formatMoney(plan.price)} <small>al mes</small></p>
            <ul>
              <li>Hasta {plan.maxUsers} usuarios, más tu contador</li>
              <li>Hasta {plan.maxInvoicesPerMonth.toLocaleString('en-US')} facturas al mes</li>
              <li>{plan.assistantQuestionsPerMonth} preguntas al asistente al mes</li>
              {PLAN_EXTRAS[plan.code].map((extra) => <li key={extra}>{extra}</li>)}
            </ul>
            {caution(plan, subscription)}
            {action(plan)}
          </article>
        ))}
      </div>
    </>
  )
}
