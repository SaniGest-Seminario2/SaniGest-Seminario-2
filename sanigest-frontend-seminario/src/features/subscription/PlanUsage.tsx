import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/features/company/usePermission'
import { useGetInvoiceUsageQuery } from '@/features/invoices/api/invoicesApi'
import type { SubscriptionBody } from './model/types'
import styles from './subscription.module.css'

const count = new Intl.NumberFormat('en-US')

function Usage({ label, used, max }: { label: string; used: number; max: number }) {
  return (
    <div className={styles.usage} data-full={used >= max || undefined}>
      <span>{label}</span>
      <strong>{count.format(used)} de {count.format(max)}</strong>
      <progress aria-label={label} value={Math.min(used, max)} max={max} />
    </div>
  )
}

/** Cuánto se ha usado de lo que incluye el plan. */
export function PlanUsage({ subscription }: { subscription: SubscriptionBody }) {
  const canReadSales = usePermission('SALES_READ')
  const { currentData: invoices } = useGetInvoiceUsageQuery(canReadSales ? subscription.companyId : skipToken,
    { refetchOnMountOrArgChange: true })
  const plan = subscription.plans.find((p) => p.code === subscription.plan)
  if (!plan) return null
  return (
    <div className={styles.usages}>
      <Usage label="Usuarios activos, sin contar un contador" used={subscription.activeUsers} max={plan.maxUsers} />
      {invoices && <Usage label="Facturas este mes" used={invoices.used} max={plan.maxInvoicesPerMonth} />}
      <Usage label="Preguntas al asistente este mes" used={subscription.assistantQuestionsUsed} max={plan.assistantQuestionsPerMonth} />
    </div>
  )
}
