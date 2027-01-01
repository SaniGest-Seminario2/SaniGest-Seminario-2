import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { AUDIT_MAX_DAYS } from '@/types/audit'

const t = translator('audit')
const common = translator('common')

/** What is wrong with the days of the filter, or `null`. Without `to`, they go until today; without `from`, they are the year before `to`. */
export function auditRangeError(from: string | undefined, to: string | undefined): string | null {
  if (!from) return null
  const last = to ?? todayIso()
  if (from > last) return common('rangeError')
  return addDays(from, AUDIT_MAX_DAYS - 1) < last ? t('rangeTooLong', { days: AUDIT_MAX_DAYS }) : null
}
