import { useState } from 'react'
import { getErrorMessage } from '@/shared/api'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, Modal } from '@/shared/ui'
import { useConfirmCheckoutMutation } from './api/subscriptionApi'
import { PLAN_LABELS, type CheckoutBody } from './model/types'
import styles from './subscription.module.css'

const TEST_CARDS = [
  { result: 'APPROVED', label: 'Visa terminada en 4242', hint: 'Se aprueba ahora y en cada renovación.' },
  { result: 'DECLINED', label: 'Visa terminada en 0002', hint: 'El banco la rechaza por fondos insuficientes.' },
  { result: 'RENEWAL_FAILS', label: 'Mastercard terminada en 0341', hint: 'Se aprueba ahora, pero el banco la rechaza al renovar.' },
] as const

type Props = { companyId: number; checkout: CheckoutBody; onPaid: () => void; onClose: () => void }

/** Sustituye en desarrollo a la página de la pasarela. Nunca pide datos de una tarjeta. */
export function SimulatedPaymentDialog({ companyId, checkout, onPaid, onClose }: Props) {
  const [card, setCard] = useState<string>(TEST_CARDS[0].result)
  const [declined, setDeclined] = useState<string | null>(null)
  const [confirm, { isLoading, error }] = useConfirmCheckoutMutation()

  const pay = async () => {
    setDeclined(null)
    const response = await confirm({ companyId, checkoutId: checkout.checkoutId, result: card })
    if (!response.data) return
    if (response.data.approved) onPaid()
    else setDeclined(response.data.declineReason ?? 'La tarjeta fue rechazada')
  }

  return (
    <Modal open title="Pagar suscripción" onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void pay() }}>
        <p>Plan {PLAN_LABELS[checkout.plan]}: <strong>{formatMoney(checkout.amount)}</strong>{checkout.upgrade
          ? ' ahora, la diferencia por lo que queda del periodo. '
          : ' al mes. '}</p>
        <p>Ambiente de pruebas: no se cobra dinero real.</p>
        {declined && <Alert variant="error" title="Pago rechazado">{declined}. Prueba con otra tarjeta.</Alert>}
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <fieldset className={styles.cards} disabled={isLoading}>
          <legend>Tarjeta</legend>
          {TEST_CARDS.map((option) => (
            <label key={option.result}>
              <input type="radio" name="card" value={option.result} checked={card === option.result}
                onChange={() => setCard(option.result)} />
              <span><strong>{option.label}</strong><small>{option.hint}</small></span>
            </label>
          ))}
        </fieldset>
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading} loadingText="Procesando…">Pagar {formatMoney(checkout.amount)}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
