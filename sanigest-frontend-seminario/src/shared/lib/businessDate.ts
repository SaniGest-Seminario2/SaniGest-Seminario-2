/** Business dates (`YYYY-MM-DD`, America/Santo_Domingo) of the business documents. */

const businessDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Santo_Domingo', year: 'numeric', month: '2-digit', day: '2-digit' })

/** Today in Santo Domingo, without depending on the browser's zone. */
export const todayIso = (now: Date = new Date()) => businessDate.format(now)

export function addDays(isoDate: string, days: number): string {
  const [year, month, day] = isoDate.split('-').map(Number)
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10)
}

/** `"2026-12-05"` → `"05/12/2026"`. */
export function formatBusinessDate(isoDate: string | null): string {
  if (!isoDate) return '—'
  const [year, month, day] = isoDate.split('-')
  return `${day}/${month}/${year}`
}

/** `"18.00"` → `"18"`: that is how rates and discounts are shown in the fields. */
export const trimPercent = (value: string) => value.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1')

/** `YYYY-MM-DD` that exists in the calendar (not `2026-02-30`). */
export function isIsoDate(value: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value)
  if (!match) return false
  const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])))
  return date.toISOString().slice(0, 10) === value
}
