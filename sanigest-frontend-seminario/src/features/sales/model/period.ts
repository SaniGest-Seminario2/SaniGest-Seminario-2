import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'

const t = translator('sales')

/**
 * Selector rápido de período. Los límites son días de calendario en la zona de la empresa (America/Santo_Domingo,
 * `todayIso`), no en la del navegador. La semana va de lunes a domingo; el mes y el año, completos.
 */

export const PERIODS = ['today', 'week', 'month', 'lastMonth', 'year'] as const
export type Period = (typeof PERIODS)[number]
export type DateRange = { from: string; to: string }

export const PERIOD_LABELS: Readonly<Record<Period, string>> = {
  today: t('period_today'), week: t('period_week'), month: t('period_month'), lastMonth: t('period_lastMonth'), year: t('period_year'),
}
/** Período por defecto, sin `from` ni `to` en la URL. */
export const DEFAULT_PERIOD: Period = 'month'

const pad = (n: number) => String(n).padStart(2, '0')
const lastDayOf = (year: number, month: number) => new Date(Date.UTC(year, month, 0)).getUTCDate()
const monthRange = (year: number, month: number): DateRange => ({
  from: `${year}-${pad(month)}-01`, to: `${year}-${pad(month)}-${pad(lastDayOf(year, month))}`,
})

export function periodRange(period: Period, now: Date = new Date()): DateRange {
  const today = todayIso(now)
  const [year, month, day] = today.split('-').map(Number)
  switch (period) {
    case 'today':
      return { from: today, to: today }
    case 'week': {
      // 0 = domingo: se cuenta como el último día de la semana.
      const weekday = new Date(Date.UTC(year, month - 1, day)).getUTCDay()
      const monday = addDays(today, -((weekday + 6) % 7))
      return { from: monday, to: addDays(monday, 6) }
    }
    case 'month':
      return monthRange(year, month)
    case 'lastMonth':
      return month === 1 ? monthRange(year - 1, 12) : monthRange(year, month - 1)
    case 'year':
      return { from: `${year}-01-01`, to: `${year}-12-31` }
  }
}

/** El período que coincide exactamente con el rango, o `null` (rango personalizado). */
export function periodOf(range: Partial<DateRange>, now: Date = new Date()): Period | null {
  return PERIODS.find((p) => {
    const r = periodRange(p, now)
    return r.from === range.from && r.to === range.to
  }) ?? null
}
