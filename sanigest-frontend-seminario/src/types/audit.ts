import { translator } from '@/shared/i18n'
import type { Schemas } from './api'

const t = translator('audit')

export type AuditLogEntry = Schemas['AuditLogEntryBody']
export type AuditChange = AuditLogEntry['changes'][number]

/** Records whose log tells what each value was before and after. */
export const AUDITED_DOCUMENTS = [
  'SALES_INVOICE', 'QUOTE', 'CREDIT_NOTE', 'CUSTOMER_PAYMENT', 'RECURRING_INVOICE', 'CUSTOMER', 'PURCHASE', 'SUPPLIER_NOTE', 'SUPPLIER_PAYMENT',
  'SUPPLIER', 'PRODUCT', 'STOCK_ADJUSTMENT', 'STOCK_TRANSFER', 'WAREHOUSE', 'MONEY_MOVEMENT', 'MONEY_ACCOUNT',
] as const
export type AuditedDocument = (typeof AUDITED_DOCUMENTS)[number]
/** What is about the company itself: its team, settings, months, plan and modules. */
const COMPANY_RECORDS = ['MEMBERSHIP', 'INVITATION', 'COMPANY', 'COMPANY_SETTINGS', 'MODULE', 'MONTH', 'SUBSCRIPTION'] as const
export const AUDITED_RECORDS = [...AUDITED_DOCUMENTS, ...COMPANY_RECORDS] as const
export type AuditedRecord = (typeof AUDITED_RECORDS)[number]

/** Actions the services record today. The contract has others, reserved for the approvals: they only have a name. */
export const AUDIT_ACTIONS = [
  'CREATED', 'UPDATED', 'DELETED', 'ISSUED', 'CREDITED', 'PAID', 'VOIDED',
  'COMPANY_CREATED', 'COMPANY_SETTINGS_UPDATED', 'COMPANY_MODULE_CHANGED', 'INVITATION_CREATED', 'INVITATION_RESENT', 'INVITATION_REVOKED',
  'INVITATION_ACCEPTED', 'INVITATION_DECLINED', 'MEMBER_ROLE_CHANGED', 'MEMBER_SUSPENDED', 'MEMBER_REACTIVATED', 'MEMBER_REMOVED', 'MEMBER_REJOINED',
  'OWNERSHIP_TRANSFERRED', 'MONTH_CLOSED', 'MONTH_REOPENED', 'TAX_FILED', 'TAX_FILING_UNDONE', 'SUBSCRIPTION_ACTIVATED', 'SUBSCRIPTION_RENEWAL_CHANGED',
] as const
export type AuditAction = (typeof AUDIT_ACTIONS)[number]

/** A code this version does not know yet gets a general name, never the code. */
export const actionLabel = (action: string): string => t(`action_${action as AuditAction}`, { defaultValue: t('otherAction') })
export const recordTypeLabel = (type: string): string => t(`type_${type as AuditedRecord}`, { defaultValue: t('otherType') })

/** Days that one query may cover, both included. */
export const AUDIT_MAX_DAYS = 366

export type AuditLogQuery = {
  companyId: number
  page: number
  size: number
  from?: string
  to?: string
  actorUserId?: string
  documentType?: AuditedRecord
  /** It needs `documentType`. Without days, it brings everything about that record. */
  documentId?: string
  action?: AuditAction
}
