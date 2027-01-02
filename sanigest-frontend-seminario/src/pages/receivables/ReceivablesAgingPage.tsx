import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { AgingReportView } from '@/components/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { receivablesApi, useGetReceivablesByCustomerQuery } from '@/apis/receivables/receivablesApi'
import { ReceivablesGuard } from '@/components/receivables/ReceivablesGuard'
import { AGING_TITLE, AGING_EMPTY } from '@/constants/receivables'

const t = translator('receivables')
const doc = translator('documents')


export function ReceivablesAgingRoute() {
  return <ReceivablesGuard><ReceivablesAgingPage /></ReceivablesGuard>
}

/** Aging of balances per customer. */
function ReceivablesAgingPage() {
  const companyId = useActiveCompanyId() as number
  const dispatch = useAppDispatch()
  const { page, setPage } = useListQueryParams({})
  const query = useGetReceivablesByCustomerQuery({ companyId, page, size: TABLE_PAGE_SIZE })
  return (
    <AgingReportView title={AGING_TITLE} description={t('agingDescription')}
      party={doc('customer')} noun={t('customersNoun')} emptyText={AGING_EMPTY} fileName={t('agingFile')} mocked={featureFlags.mockReceivables}
      list={{ path: '/receivables', param: 'customerId', label: t('viewReceivables') }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(receivablesApi.endpoints.getReceivablesByCustomer.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
