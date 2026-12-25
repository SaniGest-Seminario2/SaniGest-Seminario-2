import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { useGetSubscriptionQuery } from './api/subscriptionApi'

/** Con el plan Básico la opción se guarda, pero no envía nada: se dice junto a ella. */
export function InvoiceEmailPlanNote({ companyId }: { companyId: number }) {
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead ? companyId : skipToken)
  if (!currentData?.paymentsAvailable || currentData.plan !== 'BASIC') return null
  return <p>El correo automático de facturas funciona con el plan Pro. <Link to="/team/subscription">Ver planes</Link></p>
}
