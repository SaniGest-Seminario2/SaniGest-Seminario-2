import { translator } from '@/shared/i18n'

const common = translator('common')
const doc = translator('documents')
const t = translator('payables')

export const NO_PAYMENTS = t('noPayments')
/** Toast after recording a payment. */
export const registeredToast = (number: string) => t('paymentRecorded', { number })
/** "Compra de insumos +2": the concept and how many more lines it has. */
export const conceptText = (concept: string, lineCount: number) => (lineCount > 1 ? `${concept} +${lineCount - 1}` : concept)

/** 404 from the backend: it does not exist, is a draft, is in cash or belongs to another company. */
export const NOT_A_PAYABLE = t('notAPayable')
/** 403 from the backend: the user cannot read the type (e.g. an expense without EXPENSES_READ). */
export const NO_TYPE_ACCESS = t('noTypeAccess')
export const HAS_PAYMENTS = t('hasPayments')
export const AGING_TITLE = t('agingBySupplier')
export const AGING_EMPTY = t('agingEmpty')
export const PAYABLES_TITLE = t('title')
export const PAYABLES_DESCRIPTION = t('description')
export const MOCK_BADGE = common('mockBadge')
export const EMPTY = t('empty')
export const NO_RESULTS = t('noResults')
export const RANGE_ERROR = common('rangeError')
export const SEARCH_PLACEHOLDER = t('searchPlaceholder')
export const INCLUDE_PAID = doc('includePaid')
export const MOCK_LINK_HINT = t('mockLink')
export const NO_PURCHASES_ACCESS = t('noPurchasesAccess')
export const PAY_TITLE = t('pay')
export const CHANGED = t('changed')
export const ALREADY_PAID = t('alreadyPaid')
export const UNCERTAIN = t('uncertain')
