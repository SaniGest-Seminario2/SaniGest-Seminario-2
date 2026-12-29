import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { AgingReportView } from '@/features/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { payablesApi, useGetPayablesBySupplierQuery } from './api/payablesApi'
import { PayablesGuard } from './PayablesGuard'
import { AGING_TITLE, AGING_EMPTY } from './model/texts'

const t = translator('payables')
const doc = translator('documents')

const PAGE_SIZE = 20

export function PayablesAgingRoute() {
  return <PayablesGuard><PayablesAgingPage /></PayablesGuard>
}

/** Antigüedad de saldos por proveedor. */
function PayablesAgingPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const dispatch = useAppDispatch()
  const { page, setPage } = useListQueryParams({})
  const query = useGetPayablesBySupplierQuery({ companyId, page, size: PAGE_SIZE })
  return (
    <AgingReportView title={AGING_TITLE} description={t('agingDescription')}
      party={doc('supplier')} noun={t('suppliersNoun')} emptyText={AGING_EMPTY} fileName={t('agingFile')} mocked={featureFlags.mockPayables}
      list={{ path: '/payables', param: 'supplierId', label: t('viewPayables') }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(payablesApi.endpoints.getPayablesBySupplier.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
