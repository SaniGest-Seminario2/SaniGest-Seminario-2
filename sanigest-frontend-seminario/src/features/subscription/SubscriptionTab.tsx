import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { useToast } from '@/shared/components/Toast'
import { getErrorMessage } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, ConfirmDialog, DetailList, Panel, Spinner, type DetailItem } from '@/shared/ui'
import { useGetSubscriptionQuery, useStartCheckoutMutation, useUpdateRenewalMutation } from './api/subscriptionApi'
import { IN_BOTH_PLANS, PLAN_EXTRAS, PLAN_LABELS, STATUS_LABELS, type CheckoutBody, type PlanBody, type PlanCode, type SubscriptionBody } from './model/types'
import { PlanUsage } from './PlanUsage'
import { SimulatedPaymentDialog } from './SimulatedPaymentDialog'
import styles from './subscription.module.css'

const TONES = { TRIAL: 'info', ACTIVE: 'success', PAST_DUE: 'warning', READ_ONLY: 'danger', CANCELED: 'neutral' } as const

function summary(s: SubscriptionBody): string {
  const end = formatDateTime(s.periodEnd)
  switch (s.status) {
    case 'TRIAL': return `Tienes el plan ${PLAN_LABELS[s.plan]} gratis hasta el ${end}. Si pagas antes, no pierdes los días restantes.`
    case 'ACTIVE': return s.autoRenew
      ? `Se renueva automáticamente el ${end} con el plan ${PLAN_LABELS[s.nextPlan]}.`
      : `Cancelaste la renovación. Puedes seguir usando SaniGest hasta el ${end}.`
    case 'PAST_DUE': return `Venció el ${end}. Todo sigue funcionando hasta el ${formatDateTime(s.graceUntil)}.`
    case 'READ_ONLY':
    case 'CANCELED': return 'Puedes consultar y exportar tus datos. Elige un plan para volver a crear y modificar.'
  }
}

export function SubscriptionTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const canManage = usePermission('SUBSCRIPTION_MANAGE')
  const { currentData: subscription, error, refetch } = useGetSubscriptionQuery(companyId, { refetchOnMountOrArgChange: true })
  const [startCheckout, starting] = useStartCheckoutMutation()
  const [updateRenewal, renewal] = useUpdateRenewalMutation()
  const [checkout, setCheckout] = useState<CheckoutBody | null>(null)
  const [canceling, setCanceling] = useState(false)
  const [toast, showToast] = useToast()

  if (!subscription) {
    if (!error) return <Spinner label="Cargando suscripción…" />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }

  const active = subscription.status === 'ACTIVE'
  const pay = async (plan: PlanCode) => {
    const { data } = await startCheckout({ companyId, plan })
    if (data) setCheckout(data)
  }
  const changeRenewal = async (autoRenew: boolean, plan: PlanCode, message: string) => {
    const { data } = await updateRenewal({ companyId, autoRenew, plan })
    setCanceling(false)
    if (data) showToast(message)
  }

  const action = (plan: PlanBody) => {
    if (!canManage || !subscription.paymentsAvailable) return null
    const label = PLAN_LABELS[plan.code]
    if (!active) {
      return <Button onClick={() => void pay(plan.code)} loading={starting.isLoading}>Pagar plan {label}</Button>
    }
    const atRenewal = subscription.autoRenew && plan.code !== subscription.nextPlan && (
      <Button variant="secondary" loading={renewal.isLoading}
        onClick={() => void changeRenewal(true, plan.code, `Tu plan será ${label} desde la próxima renovación`)}>
        Cambiar a {label} al renovar
      </Button>
    )
    const upgrade = plan.code === 'PRO' && subscription.upgradePrice !== null && (
      <>
        <Button onClick={() => void pay(plan.code)} loading={starting.isLoading}>
          Pasar a {label} ahora por {formatMoney(subscription.upgradePrice)}
        </Button>
        <small>Pagas solo la diferencia por lo que queda del periodo. La fecha de renovación no cambia.</small>
      </>
    )
    return <>{upgrade}{atRenewal}</>
  }

  /** Qué implica elegir un plan menor, antes de pagarlo. */
  const caution = (plan: PlanBody) => {
    if (plan.code !== 'BASIC' || subscription.plan !== 'PRO') return null
    const overUsers = subscription.activeUsers > plan.maxUsers
    if (!overUsers && subscription.status !== 'TRIAL') return null
    return (
      <small>
        {subscription.status === 'TRIAL' && 'Si lo pagas durante la prueba, sus límites se aplican desde hoy. '}
        {overUsers && `Tienes ${subscription.activeUsers} usuarios: nadie pierde el acceso, pero no podrás agregar más.`}
      </small>
    )
  }

  const details: DetailItem[] = [
    { label: 'Plan', value: PLAN_LABELS[subscription.plan] },
    { label: subscription.status === 'TRIAL' ? 'Fin de la prueba' : 'Fin del periodo', value: formatDateTime(subscription.periodEnd) },
    { label: 'Tarjeta', value: subscription.card ? `${subscription.card.brand} terminada en ${subscription.card.last4}` : 'Sin tarjeta' },
  ]

  return (
    <>
      {toast}
      <Panel className={styles.panel}>
        <div className={styles.head}>
          <h2>Mi suscripción</h2>
          <Badge tone={TONES[subscription.status]}>{STATUS_LABELS[subscription.status]}</Badge>
        </div>
        {subscription.paymentsAvailable
          ? <p>{summary(subscription)}</p>
          : <Alert>Los pagos con tarjeta aún no están disponibles. Mientras tanto puedes usar SaniGest sin límites de tiempo.</Alert>}
        {!canManage && <Alert>Solo el propietario de la empresa puede pagar o cambiar el plan.</Alert>}
        {starting.error && <Alert variant="error">{getErrorMessage(starting.error, { 409: 'La empresa ya tiene una suscripción activa.' })}</Alert>}
        {renewal.error && <Alert variant="error">{getErrorMessage(renewal.error, { 409: 'La suscripción ya no está activa: elige un plan y paga.' })}</Alert>}
        <DetailList items={details} />
        {subscription.paymentsAvailable && <PlanUsage subscription={subscription} />}
        {canManage && active && (
          <div className={styles.actions}>
            {subscription.autoRenew
              ? <Button variant="secondary" onClick={() => setCanceling(true)}>Cancelar renovación</Button>
              : <Button loading={renewal.isLoading} onClick={() => void changeRenewal(true, subscription.nextPlan, 'Renovación reactivada')}>Reactivar renovación</Button>}
          </div>
        )}
      </Panel>

      <Panel className={styles.panel}>
        <h3>Planes</h3>
        <p>Los dos incluyen: {IN_BOTH_PLANS}.</p>
        <div className={styles.plans}>
          {subscription.plans.map((plan) => (
            <article key={plan.code} className={styles.plan} aria-label={`Plan ${PLAN_LABELS[plan.code]}`}>
              <h4>{PLAN_LABELS[plan.code]}</h4>
              <p className={styles.price}>{formatMoney(plan.price)} <small>al mes</small></p>
              <ul>
                <li>Hasta {plan.maxUsers} usuarios</li>
                <li>Hasta {plan.maxInvoicesPerMonth.toLocaleString('en-US')} facturas al mes</li>
                <li>{plan.assistantQuestionsPerMonth} preguntas al asistente al mes</li>
                {PLAN_EXTRAS[plan.code].map((extra) => <li key={extra}>{extra}</li>)}
              </ul>
              {caution(plan)}
              {action(plan)}
            </article>
          ))}
        </div>
      </Panel>

      {subscription.payments.length > 0 && (
        <Panel className={styles.panel}>
          <h3>Últimos pagos</h3>
          <ul>
            {subscription.payments.map((payment) => (
              <li key={payment.id}>
                {formatDateTime(payment.createdAt)} · {PLAN_LABELS[payment.plan]} · {formatMoney(payment.amount)} ·{' '}
                {payment.approved ? 'Aprobado' : `Rechazado: ${payment.declineReason ?? 'sin detalle'}`}
              </li>
            ))}
          </ul>
        </Panel>
      )}

      {checkout?.provider === 'SIMULATED' && (
        <SimulatedPaymentDialog companyId={companyId} checkout={checkout} onClose={() => setCheckout(null)}
          onPaid={() => { setCheckout(null); showToast('Pago aprobado: tu suscripción está activa') }} />
      )}
      <ConfirmDialog open={canceling} title="Cancelar renovación" confirmLabel="Cancelar renovación" cancelLabel="Volver" danger
        loading={renewal.isLoading} onCancel={() => setCanceling(false)}
        description={<p>Podrás usar SaniGest hasta el {formatDateTime(subscription.periodEnd)}. Después la empresa quedará en solo lectura; no se borra nada.</p>}
        onConfirm={() => void changeRenewal(false, subscription.nextPlan, 'Renovación cancelada')} />
    </>
  )
}
