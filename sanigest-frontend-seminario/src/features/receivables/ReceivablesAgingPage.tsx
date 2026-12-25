import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { AgingReportView } from '@/features/shared-ledger/AgingReportView'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { CSV_PAGE_SIZE } from '@/shared/lib/csv'
import { receivablesApi, useGetReceivablesByCustomerQuery } from './api/receivablesApi'
import { ReceivablesGuard } from './ReceivablesGuard'

export const AGING_TITLE = 'Antigüedad por cliente'
export const AGING_EMPTY = 'Ningún cliente tiene saldo pendiente'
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
    <AgingReportView title={AGING_TITLE} description="Lo que te debe cada cliente, según los días de atraso."
      party="Cliente" noun="clientes" emptyText={AGING_EMPTY} fileName="antiguedad_por_cobrar" mocked={featureFlags.mockReceivables}
      list={{ path: '/receivables', param: 'customerId', label: 'Ver cuentas por cobrar' }}
      query={query} onPageChange={setPage}
      fetchPage={(next) => dispatch(receivablesApi.endpoints.getReceivablesByCustomer.initiate(
        { companyId, page: next, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap()} />
  )
}
