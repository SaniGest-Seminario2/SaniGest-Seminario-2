import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { AgingReportView } from '@/features/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { receivablesApi, useGetReceivablesByCustomerQuery } from './api/receivablesApi'
import { ReceivablesGuard } from './ReceivablesGuard'
import { AGING_TITLE, AGING_EMPTY } from './model/texts'

const t = translator('receivables')
const doc = translator('documents')

const PAGE_SIZE = 20

export function ReceivablesAgingRoute() {
  return <ReceivablesGuard><ReceivablesAgingPage /></ReceivablesGuard>
}

/** Antigüedad de saldos por cliente. */
function ReceivablesAgingPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const dispatch = useAppDispatch()
  const { page, setPage } = useListQueryParams({})
  const query = useGetReceivablesByCustomerQuery({ companyId, page, size: PAGE_SIZE })
  return (
    <AgingReportView title={AGING_TITLE} description={t('agingDescription')}
      party={doc('customer')} noun={t('customersNoun')} emptyText={AGING_EMPTY} fileName={t('agingFile')} mocked={featureFlags.mockReceivables}
      list={{ path: '/receivables', param: 'customerId', label: t('viewReceivables') }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(receivablesApi.endpoints.getReceivablesByCustomer.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
