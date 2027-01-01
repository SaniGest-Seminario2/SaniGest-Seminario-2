import { useSearchParams } from 'react-router'
import { todayIso } from '@/shared/lib/businessDate'
import { defaultMonth, offeredMonths } from '@/services/reports/taxReport'

/** The month goes in the URL: it is returned to after correcting something on another screen. */
export function useReportMonth(): readonly [string, (month: string) => void] {
  const [search, setSearch] = useSearchParams()
  const today = todayIso()
  const requested = search.get('month')
  const month = requested && offeredMonths(today).includes(requested) ? requested : defaultMonth(today)
  const selectMonth = (value: string) => setSearch((params) => {
    params.set('month', value)
    return params
  }, { replace: true })
  return [month, selectMonth]
}
