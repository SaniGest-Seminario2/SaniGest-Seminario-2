import type { PlanCode, SubscriptionPaymentBody, SubscriptionStatus } from '@/features/subscription/model/types'

/** Contrato: docs/platform-panel.md del backend. Consumo y estado; nunca ventas, clientes ni facturas de una empresa. */

export type PlatformMonth = { month: string; newCompanies: number; cancellations: number; collected: string }

export type PlatformSummary = {
  currency: string
  statuses: Record<SubscriptionStatus, number>
  /** Lo que se cobrará al mes si renuevan todas las que tienen la renovación activa. */
  expectedMonthly: string
  /** Los últimos seis; el actual es el último. */
  months: PlatformMonth[]
  finishedTrials: number
  convertedTrials: number
  endingTrials: number
  failedRenewals: number
}

export type PlatformUsage = { used: number | null; max: number }

export type PlatformCompany = {
  companyId: number
  name: string
  taxId: string
  plan: PlanCode
  status: SubscriptionStatus
  periodEnd: string
  /** Desde cuándo queda en solo lectura si no paga. */
  blockedAt: string
  autoRenew: boolean
  failedRenewals: number
  users: PlatformUsage
  /** Del mes en curso; `used` es `null` si no se pudo consultar. */
  invoices: PlatformUsage
  assistantQuestions: PlatformUsage
  lastActivity: string | null
  createdAt: string
  /** Pro sin costo, dado por SaniGest: no vence ni se cobra. */
  complimentary: boolean
  /** Tiene o tuvo un plan pagado; si no, se puede extender su prueba. */
  paid: boolean
}

export type PlatformCompanyDetail = {
  company: PlatformCompany
  legalName: string
  email: string
  payments: SubscriptionPaymentBody[]
}

export type PlatformPayment = { companyId: number; companyName: string; payment: SubscriptionPaymentBody }

export type PlatformActionCode = 'SUMMARY_VIEWED' | 'COMPANIES_VIEWED' | 'COMPANY_OPENED' | 'PAYMENTS_VIEWED' | 'ACCESSES_VIEWED'
  | 'COMPLIMENTARY_GRANTED' | 'COMPLIMENTARY_REVOKED' | 'TRIAL_EXTENDED' | 'COMPANY_SUSPENDED' | 'COMPANY_REACTIVATED'

export type PlatformAccessEntry = {
  id: string
  occurredAt: string
  actorEmail: string
  action: PlatformActionCode
  companyId: number | null
  companyName: string | null
  reason: string | null
}

export const SITUATIONS = ['TRIAL_ENDING', 'RENEWAL_FAILED', 'CANCELLATION', 'COMPLIMENTARY'] as const
export type Situation = (typeof SITUATIONS)[number]

export const PLATFORM_STATUSES = ['ACTIVE', 'TRIAL', 'PAST_DUE', 'READ_ONLY', 'CANCELED', 'SUSPENDED'] as const satisfies readonly SubscriptionStatus[]

/** Como las ve SaniGest: "Solo lectura" es lo que le pasa a la empresa; aquí interesa que venció. */
export const PLATFORM_STATUS_LABELS: Readonly<Record<SubscriptionStatus, string>> = {
  ACTIVE: 'Activa', TRIAL: 'En prueba', PAST_DUE: 'Pago pendiente', READ_ONLY: 'Vencida', CANCELED: 'Cancelada',
  SUSPENDED: 'Suspendida',
}

export const ACTION_LABELS: Readonly<Record<PlatformActionCode, string>> = {
  SUMMARY_VIEWED: 'Vio el resumen',
  COMPANIES_VIEWED: 'Vio la lista de empresas',
  COMPANY_OPENED: 'Abrió la ficha de',
  PAYMENTS_VIEWED: 'Vio los cobros',
  ACCESSES_VIEWED: 'Vio este registro',
  COMPLIMENTARY_GRANTED: 'Dio Pro sin costo a',
  COMPLIMENTARY_REVOKED: 'Quitó Pro sin costo a',
  TRIAL_EXTENDED: 'Extendió la prueba de',
  COMPANY_SUSPENDED: 'Suspendió a',
  COMPANY_REACTIVATED: 'Reactivó a',
}

export const REASON_MIN = 5
export const REASON_MAX = 200
/** Desde hoy; lo valida company-service. */
export const TRIAL_MAX_DAYS = 90
