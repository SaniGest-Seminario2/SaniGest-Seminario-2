import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { AgingReportView } from '@/features/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { payablesApi, useGetPayablesBySupplierQuery } from './api/payablesApi'
import { PayablesGuard } from './PayablesGuard'

export const AGING_TITLE = 'Antigüedad por proveedor'
export const AGING_EMPTY = 'No tienes saldo pendiente con ningún proveedor'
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
    <AgingReportView title={AGING_TITLE} description="Lo que debes a cada proveedor, según los días de atraso."
      party="Proveedor" noun="proveedores" emptyText={AGING_EMPTY} fileName="antiguedad_por_pagar" mocked={featureFlags.mockPayables}
      list={{ path: '/payables', param: 'supplierId', label: 'Ver cuentas por pagar' }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(payablesApi.endpoints.getPayablesBySupplier.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
