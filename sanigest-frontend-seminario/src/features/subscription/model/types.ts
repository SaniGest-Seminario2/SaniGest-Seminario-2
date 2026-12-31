import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('subscription')

/** Contract: the backend's docs/subscriptions.md. */
export type PlanCode = PlanBody['code']
export type SubscriptionStatus = SubscriptionBody['status']

export type PlanBody = Schemas['SubscriptionBodies.Plan']

export type SubscriptionPaymentBody = Schemas['SubscriptionBodies.Payment']

export type SubscriptionBody = Schemas['SubscriptionBodies.Subscription']

export type CheckoutBody = Schemas['SubscriptionBodies.Checkout']

export type ConfirmationBody = Schemas['SubscriptionBodies.Confirmation']

const DAY_MS = 86_400_000

/** Trial days left; one already started counts as a whole one. */
export const trialDaysLeft = (subscription: Pick<SubscriptionBody, 'periodEnd'>, now: number) =>
  Math.max(0, Math.ceil((Date.parse(subscription.periodEnd) - now) / DAY_MS))

export const PLAN_LABELS: Readonly<Record<PlanCode, string>> = { BASIC: t('basic'), PRO: 'Pro' }

/** What both plans have: Básico runs the whole business. */
export const IN_BOTH_PLANS = t('features')

export const PLAN_EXTRAS: Readonly<Record<PlanCode, readonly string[]>> = {
  BASIC: [t('basicExtra')],
  PRO: [
    t('proForecast'),
    t('proAlerts'),
    t('proEmail'),
    t('proReminders'),
    t('proReconciliation'),
  ],
}

export const STATUS_LABELS: Readonly<Record<SubscriptionStatus, string>> = {
  TRIAL: t('trial'),
  ACTIVE: t('active'),
  PAST_DUE: t('pastDue'),
  READ_ONLY: t('readOnly'),
  CANCELED: t('canceled'),
  SUSPENDED: t('suspended'),
}

/** It is not fixed by paying: SaniGest reactivates it. */
export const suspendedText = ({ suspensionReason }: Pick<SubscriptionBody, 'suspensionReason'>) =>
  `${suspensionReason ? `${t('suspendedReason', { reason: suspensionReason.replace(/\.$/, '') })} ` : ''}${t('suspendedText')}`

/** Invoices issued this month and the ones the plan includes. */
export type InvoiceUsage = Schemas['InvoiceUsageBody']
