import { translator } from '@/shared/i18n'
import { ITBIS_DAYS } from './creditNotes'

const t = translator('invoices')
const common = translator('common')

export const CREDIT_NOTE_TITLE = t('creditNote')
export const RESTOCK_LABEL = t('restock')
export const CREDIT_NOTE_CHANGED = t('creditNoteChanged')
export const CREDIT_NOTE_UNCERTAIN = t('creditNoteUncertain')
export const WITHOUT_ITBIS = t('withoutItbis', { days: ITBIS_DAYS })
export const NOTHING_LEFT = t('nothingLeft')
export const ALREADY_ISSUED = t('alreadyIssued')
/** Mismo texto que la ficha de una venta (`features/sales/SaleDetailPage.tsx`). */
export const BACK_TO_SALES = t('backToSales')
export const PRELIMINARY_NOTE = t('preliminary')
export const SERVER_TOTALS_NOTE = t('serverTotals')
export const ADDED_TAXES_LABEL = t('addedTaxes')
export const NO_TAX_ID_HINT = t('noTaxId')
export const SPECIAL_REGIME_HINT = t('specialRegimeHint')
export const ISSUE_WARNING = t('issueWarning')
export const INVOICES_TITLE = t('title')
export const INVOICES_DESCRIPTION = t('description')
export const MOCK_BADGE = common('mockBadge')
export const EMPTY = t('empty')
export const RANGE_ERROR = common('rangeError')
/** El servidor busca en el número, el NCF y el nombre del cliente, sin acentos ni mayúsculas. */
export const SEARCH_PLACEHOLDER = t('searchPlaceholder')
export const DRAFTS_DONT_COUNT = t('draftsDontCount')
export const UNCERTAIN = t('uncertain')
export const RECEIPT_TITLE = t('printReceipt')
export const WAITING_SEAL = t('waitingSeal')
export const REJECTED_RECEIPT = t('rejectedReceipt')
export const EMPTY_CATALOG = t('emptyCatalog')
