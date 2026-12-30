import { translator } from '@/shared/i18n'

const t = translator('subscription')

/** Contract: the backend's docs/subscriptions.md. */
export type PlanCode = 'BASIC' | 'PRO'
export type SubscriptionStatus = 'TRIAL' | 'ACTIVE' | 'PAST_DUE' | 'READ_ONLY' | 'CANCELED' | 'SUSPENDED'

export type PlanBody = {
  code: PlanCode
  price: string
  maxUsers: number
  maxInvoicesPerMonth: number
  assistantQuestionsPerMonth: number
}

export type SubscriptionPaymentBody = {
  id: string
  plan: PlanCode
  amount: string
  currency: string
  approved: boolean
  declineReason: string | null
  createdAt: string
}

export type SubscriptionBody = {
  companyId: number
  plan: PlanCode
  nextPlan: PlanCode
  status: SubscriptionStatus
  periodEnd: string
  graceUntil: string
  autoRenew: boolean
  card: { brand: string; last4: string } | null
  /** Without a gateway configured nobody can pay, and the backend blocks nobody. */
  paymentsAvailable: boolean
  currency: string
  plans: PlanBody[]
  payments: SubscriptionPaymentBody[]
  /** Usage of the plan: active members and questions to the assistant in the month. */
  activeUsers: number
  assistantQuestionsUsed: number
  /** What it costs to move to Pro now; `null` if it is not possible. */
  upgradePrice: string | null
  /** Pro at no cost, given by SaniGest: it neither expires nor is charged. */
  complimentary: boolean
  /** Why SaniGest suspended it; `null` if it is not suspended. */
  suspensionReason: string | null
}

export type CheckoutBody = {
  checkoutId: string
  plan: PlanCode
  amount: string
  currency: string
  provider: string
  expiresAt: string
  /** It charges only the difference for what is left of the period. */
  upgrade: boolean
}

export type ConfirmationBody = { approved: boolean; declineReason: string | null; subscription: SubscriptionBody }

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
