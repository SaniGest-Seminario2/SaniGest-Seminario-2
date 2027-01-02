import { locale } from '@/shared/i18n'

/**
 * Dates to show: `America/Santo_Domingo` zone and Dominican format `DD/MM/YYYY h:mm a. m.` (12 h).
 * In English only `a. m.`/`AM` changes: with `MM/DD`, 03/04 would be another date for two users of the same company.
 * The backend sends ISO-8601 instants in UTC; showing them in the browser's zone would give another time if the user
 * is traveling.
 */
const ZONE = 'America/Santo_Domingo'

const dateTime = new Intl.DateTimeFormat(locale, {
  timeZone: ZONE,
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
  hour12: true,
})

/** Text for a missing or invalid value. */
export const NO_DATE = '—'

export function formatDateTime(value: string | Date | null | undefined): string {
  if (value === null || value === undefined || value === '') return NO_DATE
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return NO_DATE
  // It is built from the parts: the separator between date and time and the spaces of "p. m." (sometimes
  // non-breaking) change among engines and ICU versions.
  const parts = Object.fromEntries(dateTime.formatToParts(date).map((dateTimeFormatPart) => [dateTimeFormatPart.type, dateTimeFormatPart.value]))
  const period = (parts.dayPeriod ?? '').replace(/\s/g, ' ')
  return `${parts.day}/${parts.month}/${parts.year} ${parts.hour}:${parts.minute} ${period}`.trim()
}

const dateOnly = new Intl.DateTimeFormat(locale, { timeZone: ZONE, day: '2-digit', month: '2-digit', year: 'numeric' })

/** Only the date, `DD/MM/YYYY`, in Santo Domingo's zone. */
export function formatDate(value: string | Date | null | undefined): string {
  if (value === null || value === undefined || value === '') return NO_DATE
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return NO_DATE
  const parts = Object.fromEntries(dateOnly.formatToParts(date).map((dateTimeFormatPart) => [dateTimeFormatPart.type, dateTimeFormatPart.value]))
  return `${parts.day}/${parts.month}/${parts.year}`
}
