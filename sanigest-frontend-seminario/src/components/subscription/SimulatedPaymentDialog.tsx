import { useState } from 'react'
import { getErrorMessage } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, Modal } from '@/components/ui'
import { useConfirmCheckoutMutation } from '@/apis/subscription/subscriptionApi'
import { PLAN_LABELS, type CheckoutBody } from '@/types/subscription'
import styles from './subscription.module.css'

const t = translator('subscription')
const common = translator('common')

const TEST_CARDS = [
  { result: 'APPROVED', label: t('cardEnding', { brand: 'Visa', last4: '4242' }), hint: t('testApproved') },
  { result: 'DECLINED', label: t('cardEnding', { brand: 'Visa', last4: '0002' }), hint: t('testDeclined') },
  { result: 'RENEWAL_FAILS', label: t('cardEnding', { brand: 'Mastercard', last4: '0341' }), hint: t('testRenewalFails') },
] as const

type Props = { companyId: number; checkout: CheckoutBody; onPaid: () => void; onClose: () => void }

/** Replaces the gateway's page in development. It never asks for card data. */
export function SimulatedPaymentDialog({ companyId, checkout, onPaid, onClose }: Props) {
  const [card, setCard] = useState<string>(TEST_CARDS[0].result)
  const [declined, setDeclined] = useState<string | null>(null)
  const [confirm, { isLoading, error }] = useConfirmCheckoutMutation()

  const simulatePayment = async () => {
    setDeclined(null)
    const response = await confirm({ companyId, checkoutId: checkout.checkoutId, result: card })
    if (!response.data) return
    if (response.data.approved) onPaid()
    else setDeclined(response.data.declineReason ?? t('cardDeclined'))
  }

  return (
    <Modal open title={t('paySubscription')} onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void simulatePayment() }}>
        <p>
          <StrongText>
            {t(checkout.upgrade ? 'payUpgrade' : 'payMonthly', { plan: PLAN_LABELS[checkout.plan], amount: formatMoney(checkout.amount) })}
          </StrongText>
        </p>
        <p>{t('testPayment')}</p>
        {declined && <Alert variant="error" title={t('paymentDeclined')}>{t('tryAnotherCard', { reason: declined })}</Alert>}
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <fieldset className={styles.cards} disabled={isLoading}>
          <legend>{t('card')}</legend>
          {TEST_CARDS.map((option) => (
            <label key={option.result}>
              <input type="radio" name="card" value={option.result} checked={card === option.result}
                onChange={() => setCard(option.result)} />
              <span><strong>{option.label}</strong><small>{option.hint}</small></span>
            </label>
          ))}
        </fieldset>
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} loadingText={t('processing')}>{t('payAmount', { amount: formatMoney(checkout.amount) })}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
