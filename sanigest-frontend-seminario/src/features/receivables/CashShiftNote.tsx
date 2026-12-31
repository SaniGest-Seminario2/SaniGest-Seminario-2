import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { useGetCurrentSessionQuery } from '@/features/cash-session/api/currentSessionApi'
import { useCashAccess } from '@/features/access/cashAccess'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { Alert } from '@/shared/ui'
import { BEFORE_SHIFT, inShift, NO_SHIFT } from './model/texts'

const t = translator('receivables')

/** Whether a collection's cash will count in the count of whoever records it (the backend's docs/cash-api.md). */
export function CashShiftNote({ paymentDate }: { paymentDate: string }) {
  const companyId = useActiveCompanyId() as number
  const { canOperate } = useCashAccess()
  const { data: session } = useGetCurrentSessionQuery(canOperate ? { companyId } : skipToken)
  if (!canOperate || session === undefined) return null
  if (session === null) return <Alert>{NO_SHIFT} <Link to="/cash">{t('openShift')}</Link></Alert>
  return <Alert>{paymentDate < todayIso(new Date(session.openedAt)) ? BEFORE_SHIFT : inShift(session.number)}</Alert>
}
