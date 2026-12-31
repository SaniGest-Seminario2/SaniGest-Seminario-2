import { addDays, todayIso } from '@/shared/lib/businessDate'
import { formatDate, formatDateTime } from '@/shared/lib/formatDate'
import { SESSION_STATUS_LABELS } from './types'
import type { CashSession } from '@/features/cash-session/api/currentSessionApi'
import { translator } from '@/shared/i18n'

const t = translator('cash')

/** Duration of the shift: the same limits as the backend's `CashPolicy`. */
export const MAX_HOURS = 12
export const DEFAULT_HOURS = 8
export const hoursRange = (max: number) => t('hoursRange', { max })
const HOUR = 3_600_000
/** How far in advance the expiry is announced. */
export const WARNING_MS = 15 * 60_000

export const plusHours = (from: number, hours: number) => new Date(from + hours * HOUR).toISOString()

/** Typed hours → integer from 1 to `max`; `null` if it is not one. */
export function parseHours(value: string, max: number): number | null {
  const hours = /^\d{1,2}$/.test(value) ? Number(value) : 0
  return hours >= 1 && hours <= max ? hours : null
}

/** Whole hours that can still be added: the shift cannot expire more than 12 hours from now. */
export const extensionLimit = (expiresAt: string, now: number) =>
  Math.min(MAX_HOURS, Math.floor((now + MAX_HOURS * HOUR - Date.parse(expiresAt)) / HOUR))

/** `"hoy a las 6:00 p. m."`, `"mañana a la 1:00 a. m."` or `"el 24/12/2026 a las 6:00 p. m."`, in Santo Domingo. */
export function relativeTime(iso: string, now: number): string {
  const date = new Date(iso)
  const day = todayIso(date)
  const today = todayIso(new Date(now))
  const time = formatDateTime(date).split(' ').slice(1).join(' ')
  const at = time.startsWith('1:') ? t('atOne', { time }) : t('atHour', { time })
  if (day === today) return t('whenToday', { at })
  if (day === addDays(today, 1)) return t('whenTomorrow', { at })
  if (day === addDays(today, -1)) return t('whenYesterday', { at })
  return t('whenDate', { date: formatDate(date), at })
}

/** The shift's label in the history. "Vencido" is an open shift that only accepts the count. */
export function sessionBadge(s: Pick<CashSession, 'status' | 'expired'>): { label: string; tone: 'success' | 'warning' | 'neutral' } {
  if (s.expired) return { label: t('statusExpiredLabel'), tone: 'warning' }
  return { label: SESSION_STATUS_LABELS[s.status], tone: s.status === 'OPEN' ? 'success' : 'neutral' }
}
