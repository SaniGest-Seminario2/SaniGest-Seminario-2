import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { formatDate, formatDateTime } from '@/shared/lib/formatDate'
import { useNow } from '@/shared/hooks/useNow'
import { translator } from '@/shared/i18n'
import { Alert } from '@/shared/ui'
import { useGetSubscriptionQuery } from './api/subscriptionApi'
import { PLAN_LABELS, suspendedText, trialDaysLeft } from './model/types'
import { ContactSupport } from './ContactSupport'
import styles from './subscription.module.css'

const t = translator('subscription')

const TRIAL_NOTICE_DAYS = 7

/**
 * Notice above the company's screens. "Solo lectura" is seen by the whole team (it comes with the permissions); the
 * trial days and the expiry notices, only by whoever can see the subscription.
 */
export function SubscriptionBanner() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { permissions } = useActivePermissions()
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead && companyId !== null ? companyId : skipToken)
  const now = useNow(60_000).getTime()
  const link = canRead ? <Link to="/team/subscription">{t('seeSubscription')}</Link> : t('askOwner')

  if (permissions?.readOnly && companyId !== null && currentData?.status === 'SUSPENDED') {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title={t('suspendedTitle')}>
          <p className={styles.bannerText}>{suspendedText(currentData)} {link}</p>
          <ContactSupport companyId={companyId} />
        </Alert>
      </div>
    )
  }
  if (permissions?.readOnly) {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title={t('readOnlyTitle')}>
          {currentData && t('subscriptionExpired')} {t('readOnlyText')} {link}
        </Alert>
      </div>
    )
  }
  if (!currentData?.paymentsAvailable) return null
  if (currentData.status === 'PAST_DUE') {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title={t('pastDue')}>
          {t('payBefore', { date: formatDateTime(currentData.graceUntil) })} {link}
        </Alert>
      </div>
    )
  }
  if (currentData.status === 'TRIAL') {
    const days = trialDaysLeft(currentData, now)
    if (days > TRIAL_NOTICE_DAYS) {
      return (
        <p className={`${styles.banner} ${styles.trial}`}>
          {t('trialLeft', { plan: PLAN_LABELS[currentData.plan], n: days })} · <Link to="/team/subscription">{t('seePlans')}</Link>
        </p>
      )
    }
    return (
      <div className={styles.banner}>
        <Alert>{t('trialEnds', { date: formatDate(currentData.periodEnd) })} {link}</Alert>
      </div>
    )
  }
  return null
}
