import { locale } from '@/shared/i18n'

const format = new Intl.DateTimeFormat(locale, { month: 'long', timeZone: 'UTC' })

/** `12` → "Diciembre", con mayúscula: va suelto en una opción o al principio de una celda. */
export function monthName(month: number): string {
  const name = format.format(new Date(Date.UTC(2000, month - 1, 1)))
  return name[0].toLocaleUpperCase(locale) + name.slice(1)
}
