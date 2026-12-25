import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Link, Navigate, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { useNow } from '@/shared/hooks/useNow'
import { Alert, Button, OnboardingLayout, Panel, Spinner } from '@/shared/ui'
import { useGetSubscriptionQuery, useStartCheckoutMutation } from './api/subscriptionApi'
import { PLAN_LABELS, trialDaysLeft, type CheckoutBody, type PlanCode } from './model/types'
import { PlanCards } from './PlanCards'
import { SimulatedPaymentDialog } from './SimulatedPaymentDialog'
import styles from './subscription.module.css'

/**
 * Tras registrar la empresa: empezar la prueba o pagar. La prueba ya corre desde el alta, así que salir de aquí (o
 * recargar) equivale a elegirla. Si no hay nada que elegir, sigue de largo.
 */
export function ChoosePlanPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
      <OnboardingLayout title="Tu empresa está lista">
        {error
          ? (
            <Alert variant="error">
              <p>No pudimos cargar los planes: {getErrorMessage(error)}</p>
              <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>{' '}
              <Link to="/">Entrar a SaniGest</Link>
            </Alert>
          )
          : <Spinner label="Cargando planes…" />}
      </OnboardingLayout>
    )
  }
  if (!subscription.paymentsAvailable || subscription.status === 'ACTIVE' || subscription.status === 'SUSPENDED') return <Navigate to="/" replace />

  const pay = async (plan: PlanCode) => {
    const { data } = await startCheckout({ companyId, plan })
    if (data) setCheckout(data)
  }
  const trial = subscription.status === 'TRIAL'
  const days = trialDaysLeft(subscription, now)

  return (
    <OnboardingLayout title={trial ? 'Elige cómo empezar' : 'Elige un plan'} subtitle="Tu empresa ya está registrada.">
      {trial
        ? (
          <Panel className={styles.panel}>
            <h2>Prueba gratis de {days} días</h2>
            <p>
              Todo lo del plan {PLAN_LABELS[subscription.plan]}, sin tarjeta y sin cobros automáticos. Te avisaremos antes de que
              termine para que elijas un plan.
            </p>
            <div className={styles.actions}>
              <Button onClick={() => void navigate('/', { replace: true })}>Empezar prueba gratis</Button>
            </div>
          </Panel>
        )
        : (
          <Alert title="Sin prueba gratis">
            Este RNC o cédula ya usó su prueba. Elige un plan para empezar a trabajar; sin pagar, la empresa queda en solo
            lectura. <Link to="/">Entrar sin pagar</Link>
          </Alert>
        )}
      <Panel className={styles.panel}>
        <h2>{trial ? 'O paga ahora' : 'Planes'}</h2>
        {trial && <p>No pierdes los días de prueba: el mes pagado empieza cuando terminen.</p>}
        {starting.error && <Alert variant="error">{getErrorMessage(starting.error)}</Alert>}
        <PlanCards subscription={subscription} action={(plan) => (
          <Button variant={trial ? 'secondary' : 'primary'} loading={starting.isLoading} onClick={() => void pay(plan.code)}>
            Pagar plan {PLAN_LABELS[plan.code]}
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
