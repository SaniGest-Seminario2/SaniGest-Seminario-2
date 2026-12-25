/** Fechas de negocio (`AAAA-MM-DD`, America/Santo_Domingo) de los documentos comerciales. */

const businessDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Santo_Domingo', year: 'numeric', month: '2-digit', day: '2-digit' })

/** Hoy en Santo Domingo, sin depender de la zona del navegador. */
export const todayIso = (now: Date = new Date()) => businessDate.format(now)

export function addDays(isoDate: string, days: number): string {
  const [y, m, d] = isoDate.split('-').map(Number)
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10)
}

/** `"2026-12-05"` → `"05/12/2026"`. */
export function formatBusinessDate(isoDate: string | null): string {
  if (!isoDate) return '—'
  const [y, m, d] = isoDate.split('-')
  return `${d}/${m}/${y}`
}

/** `"18.00"` → `"18"`: así se muestran las tasas y los descuentos en los campos. */
export const trimPercent = (value: string) => value.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1')
