import { locale } from '@/shared/i18n'

const format = new Intl.DateTimeFormat(locale, { month: 'long', timeZone: 'UTC' })

/** `12` → "Diciembre", capitalized: it goes on its own in an option or at the beginning of a cell. */
export function monthName(month: number): string {
  const name = format.format(new Date(Date.UTC(2000, month - 1, 1)))
  return name[0].toLocaleUpperCase(locale) + name.slice(1)
}
