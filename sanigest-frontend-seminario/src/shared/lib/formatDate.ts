import { locale } from '@/shared/i18n'

/**
 * Fechas para mostrar: zona `America/Santo_Domingo` y formato dominicano `DD/MM/AAAA h:mm a. m.` (12 h).
 * En inglés solo cambia `a. m.`/`AM`: con `MM/DD`, 03/04 sería otra fecha para dos usuarios de la misma empresa.
 * El backend envía instantes ISO-8601 en UTC; mostrarlos en la zona del navegador daría otra hora si el usuario está
 * de viaje.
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

/** Texto para un valor ausente o inválido. */
export const NO_DATE = '—'

export function formatDateTime(value: string | Date | null | undefined): string {
  if (value === null || value === undefined || value === '') return NO_DATE
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return NO_DATE
  // Se arma desde las partes: el separador entre fecha y hora y los espacios de "p. m." (a veces no separables)
  // cambian entre motores y versiones de ICU.
  const parts = Object.fromEntries(dateTime.formatToParts(date).map((p) => [p.type, p.value]))
  const period = (parts.dayPeriod ?? '').replace(/\s/g, ' ')
  return `${parts.day}/${parts.month}/${parts.year} ${parts.hour}:${parts.minute} ${period}`.trim()
}

const dateOnly = new Intl.DateTimeFormat(locale, { timeZone: ZONE, day: '2-digit', month: '2-digit', year: 'numeric' })

/** Solo la fecha, `DD/MM/AAAA`, en la zona de Santo Domingo. */
export function formatDate(value: string | Date | null | undefined): string {
  if (value === null || value === undefined || value === '') return NO_DATE
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return NO_DATE
  const parts = Object.fromEntries(dateOnly.formatToParts(date).map((p) => [p.type, p.value]))
  return `${parts.day}/${parts.month}/${parts.year}`
}
