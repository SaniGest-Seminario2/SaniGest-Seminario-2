import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, ConfirmDialog, DetailList, Panel, Spinner } from '@/components/ui'
import type { DetailItem } from '@/shared/lib/uiTypes'
import { useGetSubscriptionQuery, useStartCheckoutMutation, useUpdateRenewalMutation } from '@/apis/subscription/subscriptionApi'
import { PLAN_LABELS, STATUS_LABELS, suspendedText, type CheckoutBody, type PlanBody, type PlanCode, type SubscriptionBody } from '@/types/subscription'
import { PlanCards } from './PlanCards'
import { PlanUsage } from './PlanUsage'
import { SimulatedPaymentDialog } from './SimulatedPaymentDialog'
import styles from './subscription.module.css'

const t = translator('subscription')
const common = translator('common')

const TONES = { TRIAL: 'info', ACTIVE: 'success', PAST_DUE: 'warning', READ_ONLY: 'danger', CANCELED: 'neutral', SUSPENDED: 'danger' } as const

function describeSubscription(subscription: SubscriptionBody): string {
  if (subscription.status === 'SUSPENDED') return suspendedText(subscription)
  if (subscription.complimentary) return t('complimentary', { plan: PLAN_LABELS[subscription.plan] })
  const date = formatDateTime(subscription.periodEnd)
  switch (subscription.status) {
    case 'TRIAL': return t('trialSummary', { plan: PLAN_LABELS[subscription.plan], date })
    case 'ACTIVE': return subscription.autoRenew
      ? t('renewsOn', { date, plan: PLAN_LABELS[subscription.nextPlan] })
      : t('renewalOff', { date })
    case 'PAST_DUE': return t('pastDueSummary', { date, grace: formatDateTime(subscription.graceUntil) })
    case 'READ_ONLY':
    case 'CANCELED': return t('readOnlySummary')
  }
}

export function SubscriptionTab() {
  const companyId = useActiveCompanyId() as number
  const canManage = usePermission('SUBSCRIPTION_MANAGE')
  const { currentData: subscription, error, refetch } = useGetSubscriptionQuery(companyId, { refetchOnMountOrArgChange: true })
  const [startCheckout, starting] = useStartCheckoutMutation()
  const [updateRenewal, renewal] = useUpdateRenewalMutation()
  const [checkout, setCheckout] = useState<CheckoutBody | null>(null)
  const [canceling, setCanceling] = useState(false)
  const [toast, showToast] = useToast()

  if (!subscription) {
    if (!error) return <Spinner label={t('loading')} />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }

  const active = subscription.status === 'ACTIVE'
  const suspended = subscription.status === 'SUSPENDED'
  const payPlan = async (plan: PlanCode) => {
    const { data } = await startCheckout({ companyId, plan })
    if (data) setCheckout(data)
  }
  const changeRenewal = async (autoRenew: boolean, plan: PlanCode, message: string) => {
    const { data } = await updateRenewal({ companyId, autoRenew, plan })
    setCanceling(false)
    if (data) showToast(message)
  }

  const renderPlanAction = (plan: PlanBody) => {
    if (!canManage || !subscription.paymentsAvailable) return null
    const label = PLAN_LABELS[plan.code]
    if (!active) {
      return <Button onClick={() => void payPlan(plan.code)} loading={starting.isLoading}>{t('payPlan', { plan: label })}</Button>
    }
    const atRenewal = subscription.autoRenew && plan.code !== subscription.nextPlan && (
      <Button variant="secondary" loading={renewal.isLoading}
        onClick={() => void changeRenewal(true, plan.code, t('planFromRenewal', { plan: label }))}>
        {t('changeAtRenewal', { plan: label })}
      </Button>
    )
    const upgrade = plan.code === 'PRO' && subscription.upgradePrice !== null && (
      <>
        <Button onClick={() => void payPlan(plan.code)} loading={starting.isLoading}>
          {t('upgradeNow', { plan: label, amount: formatMoney(subscription.upgradePrice) })}
        </Button>
        <small>{t('upgradeNote')}</small>
      </>
    )
    return <>{upgrade}{atRenewal}</>
  }

  const details: DetailItem[] = [
    { label: common('plan'), value: PLAN_LABELS[subscription.plan] },
    ...(subscription.complimentary ? [] : [{ label: subscription.status === 'TRIAL' ? t('trialEnd') : t('periodEnd'), value: formatDateTime(subscription.periodEnd) },
    { label: t('card'), value: subscription.card ? t('cardEnding', subscription.card) : t('noCard') }]),
  ]

  return (
    <>
      <Toast {...toast} />
      <Panel className={styles.panel}>
        <div className={styles.head}>
          <h2>{t('title')}</h2>
          <Badge tone={TONES[subscription.status]}>{STATUS_LABELS[subscription.status]}</Badge>
        </div>
        {subscription.paymentsAvailable || suspended
          ? <p>{describeSubscription(subscription)}</p>
          : <Alert>{t('paymentsOff')}</Alert>}
        {!canManage && !suspended && <Alert>{t('ownerOnly')}</Alert>}
        {starting.error && <Alert variant="error">{getErrorMessage(starting.error, { 409: t('alreadyActive') })}</Alert>}
        {renewal.error && <Alert variant="error">{getErrorMessage(renewal.error, { 409: t('notActive') })}</Alert>}
        <DetailList items={details} />
        {subscription.paymentsAvailable && <PlanUsage subscription={subscription} />}
        {canManage && active && !subscription.complimentary && (
          <div className={styles.actions}>
            {subscription.autoRenew
              ? <Button variant="secondary" onClick={() => setCanceling(true)}>{t('cancelRenewal')}</Button>
              : <Button loading={renewal.isLoading} onClick={() => void changeRenewal(true, subscription.nextPlan, t('renewalResumed'))}>{t('resumeRenewal')}</Button>}
          </div>
        )}
      </Panel>

      {!subscription.complimentary && !suspended && (
        <Panel className={styles.panel}>
          <h3>{t('plans')}</h3>
          <PlanCards subscription={subscription} action={renderPlanAction} />
        </Panel>
      )}

      {subscription.payments.length > 0 && (
        <Panel className={styles.panel}>
          <h3>{t('lastPayments')}</h3>
          <ul>
            {subscription.payments.map((payment) => (
              <li key={payment.id}>
                {formatDateTime(payment.createdAt)} · {PLAN_LABELS[payment.plan]} · {formatMoney(payment.amount)} ·{' '}
                {payment.approved ? t('approved') : t('declinedWith', { reason: payment.declineReason ?? t('noDetail') })}
              </li>
            ))}
          </ul>
        </Panel>
      )}

      {checkout?.provider === 'SIMULATED' && (
        <SimulatedPaymentDialog companyId={companyId} checkout={checkout} onClose={() => setCheckout(null)}
          onPaid={() => { setCheckout(null); showToast(t('paid')) }} />
      )}
      <ConfirmDialog open={canceling} title={t('cancelRenewal')} confirmLabel={t('cancelRenewal')} cancelLabel={common('back')} danger
        loading={renewal.isLoading} onCancel={() => setCanceling(false)}
        description={<p>{t('cancelText', { date: formatDateTime(subscription.periodEnd) })}</p>}
        onConfirm={() => void changeRenewal(false, subscription.nextPlan, t('renewalCanceled'))} />
    </>
  )
}
