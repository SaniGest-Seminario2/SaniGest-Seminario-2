import { translator } from '@/shared/i18n'

const t = translator('subscription')

/** Contrato: docs/subscriptions.md del backend. */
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
  /** Sin pasarela configurada nadie puede pagar, y el backend no bloquea a nadie. */
  paymentsAvailable: boolean
  currency: string
  plans: PlanBody[]
  payments: SubscriptionPaymentBody[]
  /** Consumo del plan: miembros activos y preguntas al asistente en el mes. */
  activeUsers: number
  assistantQuestionsUsed: number
  /** Lo que cuesta pasar a Pro ahora; `null` si no se puede. */
  upgradePrice: string | null
  /** Pro por cortesía de SaniGest: no vence ni se cobra. */
  complimentary: boolean
  /** Por qué la suspendió SaniGest; `null` si no está suspendida. */
  suspensionReason: string | null
}

export type CheckoutBody = {
  checkoutId: string
  plan: PlanCode
  amount: string
  currency: string
  provider: string
  expiresAt: string
  /** Cobra solo la diferencia por lo que queda del periodo. */
  upgrade: boolean
}

export type ConfirmationBody = { approved: boolean; declineReason: string | null; subscription: SubscriptionBody }

const DAY_MS = 86_400_000

/** Días de prueba que quedan; uno empezado cuenta entero. */
export const trialDaysLeft = (subscription: Pick<SubscriptionBody, 'periodEnd'>, now: number) =>
  Math.max(0, Math.ceil((Date.parse(subscription.periodEnd) - now) / DAY_MS))

export const PLAN_LABELS: Readonly<Record<PlanCode, string>> = { BASIC: t('basic'), PRO: 'Pro' }

/** Lo que tienen los dos planes: el Básico opera el negocio completo. */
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

/** No se arregla pagando: la reactiva SaniGest. */
export const suspendedText = ({ suspensionReason }: Pick<SubscriptionBody, 'suspensionReason'>) =>
  `${suspensionReason ? `${t('suspendedReason', { reason: suspensionReason.replace(/\.$/, '') })} ` : ''}${t('suspendedText')}`
