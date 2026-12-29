import { translator } from '@/shared/i18n'

const t = translator('customers')
const common = translator('common')

export const NO_SALES_ACCESS = t('noSalesAccess')
export const NO_RECEIVABLES_ACCESS = t('noReceivablesAccess')
export const NO_INVOICES = t('noInvoices')
export const NO_ACCOUNTS = t('noCreditInvoices')
export const PAYMENTS_TEXT = t('paymentsText')
export const BALANCE_ERROR = common('notAvailable')
