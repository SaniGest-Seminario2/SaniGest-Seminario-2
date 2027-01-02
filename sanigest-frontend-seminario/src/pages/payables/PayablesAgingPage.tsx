import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { AgingReportView } from '@/components/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { payablesApi, useGetPayablesBySupplierQuery } from '@/apis/payables/payablesApi'
import { PayablesGuard } from '@/components/payables/PayablesGuard'
import { AGING_TITLE, AGING_EMPTY } from '@/constants/payables'

const t = translator('payables')
const doc = translator('documents')


export function PayablesAgingRoute() {
  return <PayablesGuard><PayablesAgingPage /></PayablesGuard>
}

/** Aging of balances per supplier. */
function PayablesAgingPage() {
  const companyId = useActiveCompanyId() as number
  const dispatch = useAppDispatch()
  const { page, setPage } = useListQueryParams({})
  const query = useGetPayablesBySupplierQuery({ companyId, page, size: TABLE_PAGE_SIZE })
  return (
    <AgingReportView title={AGING_TITLE} description={t('agingDescription')}
      party={doc('supplier')} noun={t('suppliersNoun')} emptyText={AGING_EMPTY} fileName={t('agingFile')} mocked={featureFlags.mockPayables}
      list={{ path: '/payables', param: 'supplierId', label: t('viewPayables') }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(payablesApi.endpoints.getPayablesBySupplier.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
