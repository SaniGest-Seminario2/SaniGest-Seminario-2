import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { ComingSoonPage } from '@/shared/components/ComingSoonPage'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatMoney } from '@/shared/lib/money'
import { LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetSuppliersQuery } from './api/suppliersApi'
import { useSuppliersAccess } from './model/suppliersAccess'
import { SUPPLIER_STATUSES, type SupplierListItem, type SupplierStatus } from './model/types'
import { SuppliersGuard } from './SuppliersGuard'

export const SUPPLIERS_PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de proveedores aún no está disponible.'
const EMPTY = '—'

/** Estado que lleva el alta para que "Cancelar" vuelva al listado con los mismos filtros. */
export type FromSuppliersList = { from: string }

const STATUS_OPTIONS = [
  { value: '', label: 'Todos' },
  { value: 'ACTIVE', label: 'Activo' },
  { value: 'INACTIVE', label: 'Inactivo' },
] as const

const COLUMNS: readonly Column<SupplierListItem>[] = [
  { key: 'name', header: 'Proveedor', render: (s) => s.name },
  { key: 'contact', header: 'Contacto', render: (s) => s.contactName || EMPTY },
  { key: 'phone', header: 'Teléfono', render: (s) => s.phone || EMPTY },
  // Lo calculará Cuentas por pagar; mientras no exista llega null y se muestra "—".
  { key: 'balance', header: 'Balance pendiente', render: (s) => (s.outstandingBalance ? formatMoney(s.outstandingBalance) : EMPTY) },
]

export function SuppliersListRoute() {
  return <SuppliersGuard need="read"><SuppliersListPage /></SuppliersGuard>
}

/** Ficha y edición aún no existen: las acciones del listado llevan a "Próximamente" en vez de a un enlace roto. */
export function SupplierComingSoonRoute({ edit = false }: { edit?: boolean }) {
  return (
    <SuppliersGuard need={edit ? 'create' : 'read'}>
      <ComingSoonPage title="Proveedores" description={edit ? 'Edición del proveedor.' : 'Ficha del proveedor.'}
        backTo="/suppliers" backLabel="Ver proveedores" />
    </SuppliersGuard>
  )
}

/** `pages/proveedores.html` de la maqueta: listado sin indicadores, con búsqueda y filtro del servidor. */
export function SuppliersListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate } = useSuppliersAccess()
  const location = useLocation()
  const list = useListQueryParams<SupplierStatus>({ statuses: SUPPLIER_STATUSES })
  const { data, error, isFetching, refetch } = useGetSuppliersQuery({
    companyId, page: list.page, size: SUPPLIERS_PAGE_SIZE, q: list.q || undefined, status: list.status,
  })
  const from: FromSuppliersList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title="Proveedores" description="Consulta la información de proveedores."
        actions={canCreate && <LinkButton variant="primary" to="/suppliers/new" state={from}>+ Nuevo proveedor</LinkButton>} />
      <ListPanel
        caption="Proveedores"
        search={{ value: list.searchText, onChange: list.setSearchText }}
        filter={{
          value: list.status ?? '',
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as SupplierStatus)),
          options: STATUS_OPTIONS,
        }}
        columns={COLUMNS}
        rowKey={(s) => s.id}
        actions={(s) => (
          <ListRowActions>
            <LinkButton to={`/suppliers/${s.id}`}>Ver ficha</LinkButton>
            {canCreate && <LinkButton to={`/suppliers/${s.id}/edit`}>Editar</LinkButton>}
          </ListRowActions>
        )}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText="No hay proveedores para mostrar."
        noResultsText="No hay resultados."
        filtered={list.hasFilters}
      />
    </>
  )
}
