import { translator } from '@/shared/i18n'

const t = translator('reports')
const common = translator('common')

export const UNDO_FILED = t('undoFiled')
export const SAVE_DRAFT = t('saveDraft')
export const MARK_FILED = t('markFiled')
export const FILING_CHANGED = t('filingChanged')
export const MONTH_CLOSING = t('monthClosing')
export const CLOSE_MONTH = t('closeMonth')
export const REOPEN_MONTH = t('reopenMonth')
export const NOTHING_CLOSED = t('nothingClosed')
export const STATE_CHANGED = t('stateChanged')
export const NO_ROWS = t('noRows606')
export const CONSUMER_SUMMARY = t('consumerSummary')
export const REPORTS_TITLE = t('title')
export const INCOME_STATEMENT = t('incomeStatement')
export const CASH_FLOW = t('cashFlow')
export const EXPORT_LABEL = common('exportCsv')
export const BALANCES_DIFFER = t('balancesDiffer')
export const NO_BALANCES = t('noBalances')
/** Lo que comparten las pantallas del 606, el 607 y el 608. */
export const DOWNLOAD_TXT = t('downloadTxt')
