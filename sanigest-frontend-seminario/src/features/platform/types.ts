import type { PlanCode, SubscriptionPaymentBody, SubscriptionStatus } from '@/features/subscription/model/types'
import { translator } from '@/shared/i18n'

const t = translator('platform')

/** Contract: the backend's docs/platform-panel.md. Usage and status; never a company's sales, customers or invoices. */

export type PlatformMonth = { month: string; newCompanies: number; cancellations: number; collected: string }

export type PlatformSummary = {
  currency: string
  statuses: Record<SubscriptionStatus, number>
  /** What will be charged per month if all the ones with an active renewal renew. */
  expectedMonthly: string
  /** The last six; the current one is the last. */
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
  /** From when it becomes read-only if it does not pay. */
  blockedAt: string
  autoRenew: boolean
  failedRenewals: number
  users: PlatformUsage
  /** Of the current month; `used` is `null` if it could not be queried. */
  invoices: PlatformUsage
  assistantQuestions: PlatformUsage
  lastActivity: string | null
  createdAt: string
  /** Pro at no cost, given by SaniGest: it neither expires nor is charged. */
  complimentary: boolean
  /** It has or had a paid plan; if not, its trial can be extended. */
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

/** As SaniGest sees them: "Solo lectura" is what happens to the company; here what matters is that it expired. */
export const PLATFORM_STATUS_LABELS: Readonly<Record<SubscriptionStatus, string>> = {
  ACTIVE: t('active'), TRIAL: t('inTrial'), PAST_DUE: t('pastDue'), READ_ONLY: t('expired'), CANCELED: t('canceled'),
  SUSPENDED: t('suspended'),
}

export const actionText = ({ action, companyName }: Pick<PlatformAccessEntry, 'action' | 'companyName'>) =>
  t(`action_${action}`, { company: companyName ?? '' }).trim()

export const REASON_MIN = 5
export const REASON_MAX = 200
/** From today; company-service validates it. */
export const TRIAL_MAX_DAYS = 90
