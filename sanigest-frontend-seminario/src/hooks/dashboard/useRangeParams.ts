import { useSearchParams } from 'react-router'
import { isIsoDate } from '@/shared/lib/businessDate'
import { dashboardPeriodOf, dashboardRange, rangeError, type DashboardPeriod, type DateRange } from '@/services/dashboard/period'

/** A report's period in the URL (`from` and `to`). Without either, `fallback`; with an invalid one, `error` and without `range`. */
export function useRangeParams(fallback: DashboardPeriod) {
  const [params, setParams] = useSearchParams()
  const now = new Date()
  const readDateParam = (name: string) => {
    const value = params.get(name)
    return value && isIsoDate(value) ? value : undefined
  }
  const custom = params.has('from') || params.has('to')
  const initial = dashboardRange(fallback, now)
  const from = custom ? readDateParam('from') : initial.from
  const to = custom ? readDateParam('to') : initial.to
  const error = rangeError(from, to)
  const range: DateRange | null = error ? null : { from: from!, to: to! }

  const setRange = (next: { from?: string; to?: string }) => setParams((current) => {
    const out = new URLSearchParams(current)
    for (const name of ['from', 'to'] as const) out.set(name, next[name] ?? '')
    return out
  }, { replace: true })

  return { from, to, error, range, period: range ? dashboardPeriodOf(range, now) : null, setRange }
}

export type RangeParams = ReturnType<typeof useRangeParams>
