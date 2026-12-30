import { translator } from '@/shared/i18n'

const common = translator('common')
const doc = translator('documents')
const t = translator('receivables')

export { overdueText } from '@/features/shared-ledger/model/texts'
/** Toast after recording a collection. */
export const registeredToast = (number: string) => t('collectionRecorded', { number })

/** Where a collection's cash goes. */
export const inShift = (number: string) => t('inShift', { number })
export const NO_SHIFT = t('noShift')
export const BEFORE_SHIFT = t('beforeShift')

export const MOCK_LINK_HINT = t('mockLink')
export const NO_INVOICES_ACCESS = t('noInvoicesAccess')
export const NO_PAYMENTS = t('noPayments')
export const NO_PAYMENTS_ACCESS = t('noPaymentsAccess')
/** 404 from the backend: it does not exist, is a draft, is in cash or belongs to another company. */
export const NOT_A_RECEIVABLE = t('notAReceivable')
export const HAS_COLLECTIONS = t('hasCollections')
export const AGING_TITLE = t('agingByCustomer')
export const AGING_EMPTY = t('agingEmpty')
export const RECEIVABLES_TITLE = t('title')
export const RECEIVABLES_DESCRIPTION = t('description')
export const MOCK_BADGE = common('mockBadge')
export const EMPTY = t('empty')
export const NO_RESULTS = t('noResults')
export const RANGE_ERROR = common('rangeError')
export const SEARCH_PLACEHOLDER = t('searchPlaceholder')
export const INCLUDE_PAID = doc('includePaid')
export const CHANGED = t('changed')
export const ALREADY_PAID = t('alreadyPaid')
export const UNCERTAIN = t('uncertain')
