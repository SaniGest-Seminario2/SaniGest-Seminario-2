import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { relativeTime } from '@/services/cash/sessionTime'
import type { CashSession } from '@/types/cashSession'
import { locale, translator } from '@/shared/i18n'

const t = translator('cash')

export const CASH_TITLE = t('title')
export const CASH_DESCRIPTION = t('description')
export const SESSIONS_TITLE = t('sessionsTitle')
export const MOCK_BADGE = translator('common')('mockBadge')
export const OPEN_LABEL = t('open')
export const CLOSE_LABEL = t('close')
export const CLOSED_STATUS = t('closedStatus')
export const OPEN_FIRST = t('openFirst')
export const SEARCH_PLACEHOLDER = t('searchPlaceholder')
export const NO_PENDING = t('noPending')
export const NO_PENDING_RESULTS = t('noPendingResults')
export const NO_COLLECTIONS = t('noPayments')
export const CASH_SALES_TITLE = t('cashSalesTitle')
export const CASH_REFUNDS_TITLE = t('cashRefunds')
export const RECEIPT_TITLE = t('receiptTitle')
export const CLOSING_TITLE = t('closingResult')
export const GO_TO_CASH = t('goToCash')
export const SESSIONS_DESCRIPTION = t('sessionsDescription')
export const OWN_ONLY = t('ownOnly')
export const CASHIER_FILTER = t('cashier')
export const EDITOR_TITLE = t('collectTitle')
export const CONFIRM_COLLECTION = t('confirmCollect')
export const ADD_TENDER = t('addTender')
export const OPEN_TITLE = t('openTitle')
export const CLOSE_TITLE = t('closeTitle')
export const CONFIRM_CLOSE = t('confirmClose')
export const OPENING_PROMPT = t('openPrompt')

export const SESSION_CHANGED = t('sessionChanged')
export const ALREADY_OPEN = t('alreadyOpen')
export const INVOICE_CHANGED = t('invoiceChanged')
export const ALREADY_PAID = t('alreadyPaid')
/** After a 409 when collecting, the shift was no longer open (it was closed in another tab, for example). */
export const SESSION_NOT_OPEN = t('sessionNotOpen')
/** After a 409 when collecting, the shift is still open but expired. */
export const SESSION_EXPIRED = t('sessionExpired')
export const EXPIRED_NOTICE = t('expiredNotice')
export const COUNT_FIRST = t('countFirst')
export const COUNT_LABEL = t('count')
export const EXTEND_LABEL = t('extend')
export const EXTEND_UNCERTAIN = t('extendUncertain')
export const SESSION_NOT_FOUND = t('sessionNotFound')
export const UNCERTAIN = t('uncertain')

/** `"2026-12-23T12:03:00Z"` → `"08:03"` in Santo Domingo. */
const time = new Intl.DateTimeFormat(locale, { timeZone: 'America/Santo_Domingo', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
export const formatTime = (iso: string) => time.format(new Date(iso))

/** With the date: a shift may still be open from another day. */
export function openStatus(cashSession: CashSession, now: number): string {
  const opened = t('statusOpened', { number: cashSession.number, date: formatDateTime(cashSession.openedAt), float: formatMoney(cashSession.openingFloat) })
  if (!cashSession.expiresAt) return t('statusOpen', { opened })
  const when = relativeTime(cashSession.expiresAt, now)
  return cashSession.expired ? t('statusExpired', { opened, when }) : t('statusExpires', { opened, when })
}
export const expiresSoon = (expiresAt: string, now: number) => t('expiresSoon', { when: relativeTime(expiresAt, now) })
export const extendedMessage = (expiresAt: string, now: number) => t('extended', { when: relativeTime(expiresAt, now) })
export const sessionClosed = (number: string) => t('sessionClosed', { number })
export const collectedMessage = (number: string) => t('paymentRecorded', { number })
export const closingPrompt = (expected: string) => t('closePrompt', { expected: formatMoney(expected) })
