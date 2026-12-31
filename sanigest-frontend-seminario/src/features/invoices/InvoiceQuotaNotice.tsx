import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { translator } from '@/shared/i18n'
import { Alert } from '@/shared/ui'
import { useGetInvoiceUsageQuery } from '@/features/subscription/api/subscriptionApi'

const t = translator('invoices')

const WARN_FROM = 0.8

/** Gives notice before reaching the plan's invoice limit, so that it does not come as a surprise in the middle of a sale. */
export function InvoiceQuotaNotice({ companyId }: { companyId: number }) {
  const canRead = usePermission('SALES_READ')
  const canSeePlans = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetInvoiceUsageQuery(canRead ? companyId : skipToken)
  if (!currentData?.max || currentData.used < currentData.max * WARN_FROM) return null
  const left = Math.max(0, currentData.max - currentData.used)
  const link = canSeePlans ? <Link to="/team/subscription">{t('seePlans')}</Link> : t('askOwner')
  return left === 0
    ? <Alert variant="error">{t('quotaReached', { max: currentData.max })} {link}</Alert>
    : <Alert>{t('quotaLeft', { count: left, max: currentData.max })} {link}</Alert>
}
