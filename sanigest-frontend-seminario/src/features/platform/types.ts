import type { SubscriptionStatus } from '@/features/subscription/model/types'
import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('platform')

/** Contract: the backend's docs/platform-panel.md. Usage and status; never a company's sales, customers or invoices. */

export type PlatformMonth = Schemas['PlatformBodies.Month']

export type PlatformSummary = Schemas['PlatformBodies.Summary']

export type PlatformUsage = Schemas['PlatformBodies.Usage']

export type PlatformCompany = Schemas['PlatformBodies.Company']

export type PlatformCompanyDetail = Schemas['PlatformBodies.CompanyDetail']

export type PlatformPayment = Schemas['PlatformBodies.CompanyPayment']

export type PlatformActionCode = PlatformAccessEntry['action']

export type PlatformAccessEntry = Schemas['PlatformBodies.Access']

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
