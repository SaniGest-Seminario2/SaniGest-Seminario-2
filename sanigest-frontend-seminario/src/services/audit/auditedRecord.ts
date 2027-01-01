import { MODULE_TEXTS } from '@/constants/company'
import { quotePath, recurringPath } from '@/services/invoices/paths'
import { translator } from '@/shared/i18n'
import { monthName } from '@/shared/lib/monthName'
import type { AuditLogEntry } from '@/types/audit'
import type { CompanyModule } from '@/types/company'
import type { AuditNames } from './changeTexts'

const t = translator('audit')

type RecordOfEntry = Pick<AuditLogEntry, 'documentType' | 'documentId' | 'documentNumber'>

/** Those with a page of their own. */
const PATHS: Readonly<Record<string, (id: string) => string>> = {
  SALES_INVOICE: (id) => `/invoices/${id}`,
  QUOTE: quotePath,
  RECURRING_INVOICE: recurringPath,
  CUSTOMER: (id) => `/customers/${id}`,
  PURCHASE: (id) => `/purchases/${id}`,
  SUPPLIER: (id) => `/suppliers/${id}`,
  PRODUCT: (id) => `/products/${id}`,
  STOCK_TRANSFER: (id) => `/inventory/transfers/${id}`,
  WAREHOUSE: (id) => `/inventory/warehouses/${id}`,
}

/** `null` if it has no page, or no longer has one because it was deleted. */
export function recordPath({ documentType, documentId, action }: RecordOfEntry & Pick<AuditLogEntry, 'action'>): string | null {
  if (documentType === null || documentId === null || action === 'DELETED' || !Object.hasOwn(PATHS, documentType)) return null
  return PATHS[documentType](documentId)
}

/** What people call the record (`FAC-000012`, a customer's name, a module, a month); `null` if it has no name. */
export function recordName({ documentType, documentId, documentNumber }: RecordOfEntry, names: AuditNames): string | null {
  if (documentType === 'MODULE') return MODULE_TEXTS[documentId as CompanyModule]?.name ?? null
  if (documentType === 'MONTH') {
    const [, year, month] = /^(\d{4})-(\d{2})$/.exec(documentId ?? '') ?? []
    return month ? t('monthOf', { month: monthName(Number(month)), year }) : null
  }
  // The initial accounts have no name of their own until the company writes one.
  if (documentType === 'MONEY_ACCOUNT' && documentId !== null) return documentNumber ?? names.account(documentId)
  return documentNumber
}
