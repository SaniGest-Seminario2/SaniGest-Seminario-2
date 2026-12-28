import { skipToken } from '@reduxjs/toolkit/query'
import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetPurchasesQuery } from './api/purchasesApi'
import { formatBusinessDate } from './model/mappers'
import { usePurchasesAccess } from './model/purchasesAccess'
import {
  PURCHASE_TYPE_LABELS, PURCHASE_TYPES, STATUS_FILTER_LABELS, STATUS_FILTERS,
  type PurchaseStatusFilter, type PurchaseSummary, type PurchaseType,
} from './model/types'
import { PurchasesGuard } from './PurchasesGuard'
import { PurchaseStatusBadge } from './PurchaseStatusBadge'

export const PURCHASES_TITLE = 'Compras y gastos'
export const PURCHASES_DESCRIPTION = 'Control de adquisiciones y obligaciones comerciales.'
const PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de compras y gastos no está disponible en este momento.'
const EMPTY = 'No hay operaciones para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'

type Filters = { type: PurchaseType; status: PurchaseStatusFilter }
const FILTERS = { type: PURCHASE_TYPES, status: STATUS_FILTERS } as const
const DATES = ['from', 'to'] as const
const typeOptions = (types: readonly PurchaseType[]) => [
  { value: '', label: 'Todas las operaciones' }, ...types.map((value) => ({ value, label: PURCHASE_TYPE_LABELS[value] })),
]
const STATUS_OPTIONS = [
  { value: '', label: 'Todos los estados' }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] })),
]

/** Primera línea y "+N" con las demás. */
const conceptOf = (p: Pick<PurchaseSummary, 'concept' | 'lineCount'>) =>
  (p.lineCount > 1 ? `${p.concept} +${p.lineCount - 1}` : p.concept)

const COLUMNS: readonly Column<PurchaseSummary>[] = [
  { key: 'number', header: 'Documento', render: (p) => <RecordLink to={`/purchases/${p.id}`}>{p.number}</RecordLink> },
  { key: 'concept', header: 'Concepto', render: conceptOf },
  { key: 'supplier', header: 'Proveedor', render: (p) => p.supplierName },
  { key: 'date', header: 'Fecha', render: (p) => formatBusinessDate(p.documentDate) },
  { key: 'type', header: 'Tipo', render: (p) => PURCHASE_TYPE_LABELS[p.type] },
  { key: 'total', header: 'Total', align: 'end', render: (p) => formatMoney(p.total) },
  { key: 'balance', header: 'Saldo', align: 'end', render: (p) => formatMoney(p.balance) },
  { key: 'status', header: 'Estado', render: (p) => <PurchaseStatusBadge status={p.status} paymentStatus={p.paymentStatus} /> },
]

export function PurchasesListRoute() {
  return <PurchasesGuard need="read"><PurchasesListPage /></PurchasesGuard>
}

/** `#listado-compras` de la maqueta (pages/compras.html): indicadores del filtro y listado paginado en el servidor. */
function PurchasesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, readableTypes } = usePurchasesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  // Un tipo que el usuario no puede leer se descarta: el servidor respondería 403.
  const type = list.filters.type && readableTypes.includes(list.filters.type) ? list.filters.type : undefined
  const can = (t: PurchaseType) => readableTypes.includes(t)
  const { data, error, isFetching, refetch } = useGetPurchasesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, ...list.filters, type, from, to,
  })
  const shown = rangeError ? undefined : data
  // Lo llevan el alta y la ficha para volver al listado con los mismos filtros.
  const fromList: FromList = { from: location.pathname + location.search }
  const money = (value: string | undefined) => value && formatMoney(value)

  return (
    <>
      <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION}
        actions={<>
          {can('PURCHASE') && <LinkButton to="/purchases/received">Facturas recibidas</LinkButton>}
          {canCreate && <LinkButton variant="primary" to="/purchases/new" state={fromList}>+ Registrar compra o gasto</LinkButton>}
        </>} />
      <Indicators items={[
        ...(can('PURCHASE') ? [{ label: 'Compras', value: money(shown?.summary.purchases) }] : []),
        ...(can('EXPENSE') ? [{ label: 'Gastos operativos', value: money(shown?.summary.expenses) }] : []),
        ...(can('ASSET') ? [{ label: 'Activos', value: money(shown?.summary.assets) }] : []),
        { label: 'Saldo pendiente', value: money(shown?.summary.outstanding) },
        { label: 'Importe pagado de estas operaciones', value: money(shown?.summary.paid) },
        { label: 'Total de operaciones', value: money(shown?.summary.total) },
      ]} />
      <ListPanel
        caption="Compras y gastos"
        search={{
          value: list.searchText, onChange: list.setSearchText, placeholder: 'Buscar proveedor, documento o concepto', label: 'Buscar',
        }}
        filter={[
          {
            label: 'Tipo', value: type ?? '', options: typeOptions(readableTypes),
            onChange: (value) => list.setFilter('type', value === '' ? undefined : (value as PurchaseType)),
          },
          {
            label: 'Estado', value: list.filters.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as PurchaseStatusFilter)),
          },
        ]}
        extraFilters={(
          <>
            <label>Desde <input type="date" value={from ?? ''} max={to}
              onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>Hasta <input type="date" value={to ?? ''} min={from}
              onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        note={featureFlags.mockPurchases && 'Datos de demostración'}
        columns={COLUMNS}
        rowKey={(p) => p.id}
        actions={(p) => <LinkButton to={`/purchases/${p.id}`} state={fromList}>Ver detalle</LinkButton>}
        data={shown}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={EMPTY}
        filtered={list.hasFilters}
        showTotal
      />
    </>
  )
}
