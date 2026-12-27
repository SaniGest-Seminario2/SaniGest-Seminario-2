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
import { PLAN_LABELS, STATUS_LABELS, suspendedText, type CheckoutBody, type PlanBody, type PlanCode, type SubscriptionBody } from './model/types'
import { PlanCards } from './PlanCards'
import { PlanUsage } from './PlanUsage'
import { SimulatedPaymentDialog } from './SimulatedPaymentDialog'
import styles from './subscription.module.css'

const TONES = { TRIAL: 'info', ACTIVE: 'success', PAST_DUE: 'warning', READ_ONLY: 'danger', CANCELED: 'neutral', SUSPENDED: 'danger' } as const

function summary(s: SubscriptionBody): string {
  if (s.status === 'SUSPENDED') return suspendedText(s)
  if (s.complimentary) return `SaniGest te da el plan ${PLAN_LABELS[s.plan]} sin costo. No vence y no se te cobrará.`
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
  const suspended = subscription.status === 'SUSPENDED'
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

  const details: DetailItem[] = [
    { label: 'Plan', value: PLAN_LABELS[subscription.plan] },
    ...(subscription.complimentary ? [] : [{ label: subscription.status === 'TRIAL' ? 'Fin de la prueba' : 'Fin del periodo', value: formatDateTime(subscription.periodEnd) },
    { label: 'Tarjeta', value: subscription.card ? `${subscription.card.brand} terminada en ${subscription.card.last4}` : 'Sin tarjeta' }]),
  ]

  return (
    <>
      {toast}
      <Panel className={styles.panel}>
        <div className={styles.head}>
          <h2>Mi suscripción</h2>
          <Badge tone={TONES[subscription.status]}>{STATUS_LABELS[subscription.status]}</Badge>
        </div>
        {subscription.paymentsAvailable || suspended
          ? <p>{summary(subscription)}</p>
          : <Alert>El pago con tarjeta no está disponible en este momento. Mientras tanto, tu empresa sigue activa y no se te cobrará.</Alert>}
        {!canManage && !suspended && <Alert>Solo el propietario de la empresa puede pagar o cambiar el plan.</Alert>}
        {starting.error && <Alert variant="error">{getErrorMessage(starting.error, { 409: 'La empresa ya tiene una suscripción activa.' })}</Alert>}
        {renewal.error && <Alert variant="error">{getErrorMessage(renewal.error, { 409: 'La suscripción ya no está activa: elige un plan y paga.' })}</Alert>}
        <DetailList items={details} />
        {subscription.paymentsAvailable && <PlanUsage subscription={subscription} />}
        {canManage && active && !subscription.complimentary && (
          <div className={styles.actions}>
            {subscription.autoRenew
              ? <Button variant="secondary" onClick={() => setCanceling(true)}>Cancelar renovación</Button>
              : <Button loading={renewal.isLoading} onClick={() => void changeRenewal(true, subscription.nextPlan, 'Renovación reactivada')}>Reactivar renovación</Button>}
          </div>
        )}
      </Panel>

      {!subscription.complimentary && !suspended && (
        <Panel className={styles.panel}>
          <h3>Planes</h3>
          <PlanCards subscription={subscription} action={action} />
        </Panel>
      )}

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
