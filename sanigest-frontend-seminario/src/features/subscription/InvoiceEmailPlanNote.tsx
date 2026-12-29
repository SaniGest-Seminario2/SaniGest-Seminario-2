import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { translator } from '@/shared/i18n'
import { useGetSubscriptionQuery } from './api/subscriptionApi'

const t = translator('subscription')

/** Con el plan Básico la opción se guarda, pero no envía nada: se dice junto a ella. */
export function InvoiceEmailPlanNote({ companyId }: { companyId: number }) {
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead ? companyId : skipToken)
  if (!currentData?.paymentsAvailable || currentData.plan !== 'BASIC') return null
  return <p>{t('emailNote')} <Link to="/team/subscription">{t('seePlans')}</Link></p>
}
