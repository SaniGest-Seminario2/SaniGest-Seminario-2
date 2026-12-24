/** Contrato: docs/subscriptions.md del backend. */
export type PlanCode = 'BASIC' | 'PRO'
export type SubscriptionStatus = 'TRIAL' | 'ACTIVE' | 'PAST_DUE' | 'READ_ONLY' | 'CANCELED'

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
}

export type CheckoutBody = {
  checkoutId: string
  plan: PlanCode
  amount: string
  currency: string
  provider: string
  expiresAt: string
}

export type ConfirmationBody = { approved: boolean; declineReason: string | null; subscription: SubscriptionBody }

export const PLAN_LABELS: Readonly<Record<PlanCode, string>> = { BASIC: 'Básico', PRO: 'Pro' }

export const STATUS_LABELS: Readonly<Record<SubscriptionStatus, string>> = {
  TRIAL: 'Prueba gratis',
  ACTIVE: 'Activa',
  PAST_DUE: 'Pago pendiente',
  READ_ONLY: 'Solo lectura',
  CANCELED: 'Cancelada',
}
