/** Business dates (`YYYY-MM-DD`, America/Santo_Domingo) of the business documents. */

const businessDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Santo_Domingo', year: 'numeric', month: '2-digit', day: '2-digit' })

/** Today in Santo Domingo, without depending on the browser's zone. */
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

/** `"18.00"` → `"18"`: that is how rates and discounts are shown in the fields. */
export const trimPercent = (value: string) => value.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1')
