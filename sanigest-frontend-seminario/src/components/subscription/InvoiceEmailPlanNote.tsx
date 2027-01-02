import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { usePermission } from '@/hooks/company/usePermission'
import { translator } from '@/shared/i18n'
import { useGetSubscriptionQuery } from '@/apis/subscription/subscriptionApi'

const t = translator('subscription')

/** With the Básico plan the option is saved, but it sends nothing: it is said next to it. */
export function InvoiceEmailPlanNote({ companyId }: { companyId: number }) {
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead ? companyId : skipToken)
  if (!currentData?.paymentsAvailable || currentData.plan !== 'BASIC') return null
  return <p>{t('emailNote')} <Link to="/team/subscription">{t('seePlans')}</Link></p>
}
