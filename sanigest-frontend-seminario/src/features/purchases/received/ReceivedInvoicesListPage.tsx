import { useState } from 'react'
import { Link, useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetReceivedInvoicesQuery } from './receivedInvoicesApi'
import { ReceivedGuard } from './ReceivedGuard'
import { ReceivedStatusBadge } from './ReceivedStatusBadge'
import { SimulateReceivedModal } from './SimulateReceivedModal'
import { RECEIVED_STATUS_LABELS, RECEIVED_STATUSES, receivedPath, type ReceivedInvoice, type ReceivedStatus } from './types'

const PAGE_SIZE = 20
const STATUS_OPTIONS = [
  { value: '', label: 'Todas' }, ...RECEIVED_STATUSES.map((value) => ({ value, label: RECEIVED_STATUS_LABELS[value] })),
]

export function ReceivedInvoicesRoute() {
  return <ReceivedGuard><ReceivedInvoicesListPage /></ReceivedGuard>
}

/** Facturas electrónicas que los proveedores enviaron a la empresa. */
function ReceivedInvoicesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const canRespond = usePermission('PURCHASES_CREATE')
  const location = useLocation()
  const list = useListQueryParams<ReceivedStatus>({ statuses: RECEIVED_STATUSES })
  const { data, error, isFetching, refetch } = useGetReceivedInvoicesQuery({
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, status: list.status,
  }, { refetchOnMountOrArgChange: true })
  const [simulating, setSimulating] = useState(false)
  const [toast, showToast] = useToast()
  const from: FromList = { from: location.pathname + location.search }

  const columns: readonly Column<ReceivedInvoice>[] = [
    {
      key: 'issuer', header: 'Proveedor', render: (r) => (
        <>{r.issuerName}<span className={styles.sub}>{formatTaxId(r.issuerTaxId)}</span></>
      ),
    },
    { key: 'ncf', header: 'e-NCF', render: (r) => r.ncf },
    { key: 'date', header: 'Fecha', render: (r) => formatBusinessDate(r.issueDate) },
    { key: 'total', header: 'Total', align: 'end', render: (r) => formatMoney(r.total) },
    { key: 'status', header: 'Respuesta', render: (r) => <ReceivedStatusBadge status={r.status} /> },
    {
      key: 'purchase', header: 'Compra', render: (r) => (r.purchase
        ? <Link to={`/purchases/${r.purchase.id}`} state={from}>{r.purchase.number}</Link> : 'Sin registrar'),
    },
  ]

  return (
    <>
      <PageHeader title="Facturas recibidas" description="Facturas electrónicas que te enviaron tus proveedores."
        actions={<>
          <LinkButton to="/purchases">Compras y gastos</LinkButton>
          {data?.simulated && canRespond && <Button onClick={() => setSimulating(true)}>Recibir factura de prueba</Button>}
        </>} />
      <ListPanel
        caption="Facturas recibidas"
        search={{
          value: list.searchText, onChange: list.setSearchText, placeholder: 'Buscar proveedor, RNC o e-NCF', label: 'Buscar',
        }}
        filter={{
          label: 'Respuesta', value: list.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as ReceivedStatus)),
        }}
        columns={columns}
        rowKey={(r) => r.id}
        actions={(r) => <LinkButton to={receivedPath(r.id)} state={from}>Ver detalle</LinkButton>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={data?.available === false
          ? 'La recepción de facturas electrónicas no está disponible en este momento.' : 'Aún no has recibido facturas electrónicas.'}
        noResultsText="No hay facturas recibidas para mostrar"
        filtered={list.hasFilters}
        noun="facturas"
        showTotal
      />
      {simulating && (
        <SimulateReceivedModal companyId={companyId} onClose={() => setSimulating(false)}
          onReceived={(invoice) => { setSimulating(false); showToast(`Llegó la factura ${invoice.ncf}`) }} />
      )}
      {toast}
    </>
  )
}
