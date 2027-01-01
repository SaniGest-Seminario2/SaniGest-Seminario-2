import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Link, Navigate, useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useActivePermissions, usePermission } from '@/hooks/company/usePermission'
import { getErrorMessage } from '@/errors/apiError'
import { useNow } from '@/hooks/common/useNow'
import { translator } from '@/shared/i18n'
import { Alert, Button, OnboardingLayout, Panel, Spinner } from '@/components/ui'
import { useGetSubscriptionQuery, useStartCheckoutMutation } from '@/apis/subscription/subscriptionApi'
import { PLAN_LABELS, trialDaysLeft, type CheckoutBody, type PlanCode } from '@/types/subscription'
import { PlanCards } from '@/components/subscription/PlanCards'
import { SimulatedPaymentDialog } from '@/components/subscription/SimulatedPaymentDialog'
import styles from '@/components/subscription/subscription.module.css'

const t = translator('subscription')
const common = translator('common')

/**
 * After registering the company: start the trial or pay. The trial already runs from the creation, so leaving here
 * (or reloading) is the same as choosing it. If there is nothing to choose, it moves on.
 */
export function ChoosePlanPage() {
  const companyId = useActiveCompanyId() as number
  const canManage = usePermission('SUBSCRIPTION_MANAGE')
  const { isLoading } = useActivePermissions()
  const navigate = useNavigate()
  const { currentData: subscription, error, refetch } = useGetSubscriptionQuery(canManage ? companyId : skipToken)
  const [startCheckout, starting] = useStartCheckoutMutation()
  const [checkout, setCheckout] = useState<CheckoutBody | null>(null)
  const now = useNow(60_000).getTime()

  if (!canManage && !isLoading) return <Navigate to="/" replace />
  if (!subscription) {
    return (
      <OnboardingLayout title={t('ready')}>
        {error
          ? (
            <Alert variant="error">
              <p>{t('plansFailed', { reason: getErrorMessage(error) })}</p>
              <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>{' '}
              <Link to="/">{t('enter')}</Link>
            </Alert>
          )
          : <Spinner label={t('loadingPlans')} />}
      </OnboardingLayout>
    )
  }
  if (!subscription.paymentsAvailable || subscription.status === 'ACTIVE' || subscription.status === 'SUSPENDED') return <Navigate to="/" replace />

  const payPlan = async (plan: PlanCode) => {
    const { data } = await startCheckout({ companyId, plan })
    if (data) setCheckout(data)
  }
  const trial = subscription.status === 'TRIAL'
  const days = trialDaysLeft(subscription, now)

  return (
    <OnboardingLayout title={trial ? t('chooseStart') : t('choosePlan')} subtitle={t('registered')}>
      {trial
        ? (
          <Panel className={styles.panel}>
            <h2>{t('trialTitle', { count: days })}</h2>
            <p>
              {t('trialText', { plan: PLAN_LABELS[subscription.plan] })}
            </p>
            <div className={styles.actions}>
              <Button onClick={() => void navigate('/', { replace: true })}>{t('startTrial')}</Button>
            </div>
          </Panel>
        )
        : (
          <Alert title={t('noTrial')}>
            {t('noTrialText')} <Link to="/">{t('enterWithoutPaying')}</Link>
          </Alert>
        )}
      <Panel className={styles.panel}>
        <h2>{trial ? t('orPay') : t('plans')}</h2>
        {trial && <p>{t('keepTrial')}</p>}
        {starting.error && <Alert variant="error">{getErrorMessage(starting.error)}</Alert>}
        <PlanCards subscription={subscription} action={(plan) => (
          <Button variant={trial ? 'secondary' : 'primary'} loading={starting.isLoading} onClick={() => void payPlan(plan.code)}>
            {t('payPlan', { plan: PLAN_LABELS[plan.code] })}
          </Button>
        )} />
      </Panel>
      {checkout?.provider === 'SIMULATED' && (
        <SimulatedPaymentDialog companyId={companyId} checkout={checkout} onClose={() => setCheckout(null)}
          onPaid={() => void navigate('/', { replace: true })} />
      )}
    </OnboardingLayout>
  )
}
