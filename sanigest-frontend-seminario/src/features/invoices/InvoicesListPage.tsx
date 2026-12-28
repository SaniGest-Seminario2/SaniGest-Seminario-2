import { skipToken } from '@reduxjs/toolkit/query'
import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { QUOTES_PATH } from '@/features/quotes/model/types'
import { RECURRING_PATH } from '@/features/recurring-invoices/model/types'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetInvoicesQuery } from './api/invoicesApi'
import { ElectronicStatusBadge } from './ElectronicStatusBadge'
import { InvoicesGuard } from './InvoicesGuard'
import { InvoiceStatusBadge } from './InvoiceStatusBadge'
import { isAnnulled } from './model/creditNotes'
import { useInvoicesAccess } from './model/invoicesAccess'
import {
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, STATUS_FILTER_LABELS, STATUS_FILTERS,
  type InvoicesTotals, type InvoiceStatusFilter, type InvoiceSummary, type PaymentCondition,
} from './model/types'
import styles from './InvoicesListPage.module.css'

export const INVOICES_TITLE = 'Facturación'
export const INVOICES_DESCRIPTION = 'Consulta la información de facturación.'
export const MOCK_BADGE = 'Datos de prueba'
export const EMPTY = 'No hay facturas para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
/** El servidor busca en el número, el NCF y el nombre del cliente, sin acentos ni mayúsculas. */
export const SEARCH_PLACEHOLDER = 'Buscar número, NCF o cliente'
export const DRAFTS_DONT_COUNT = 'Los borradores no suman'
const PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de facturas no está disponible en este momento.'

type Filters = { status: InvoiceStatusFilter; paymentCondition: PaymentCondition }
const FILTERS = { status: STATUS_FILTERS, paymentCondition: PAYMENT_CONDITIONS } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: 'Todos' }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const CONDITION_OPTIONS = [
  { value: '', label: 'Todas las condiciones' }, ...PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] })),
]

const COLUMNS: readonly Column<InvoiceSummary>[] = [
  { key: 'number', header: 'Número', render: (i) => <RecordLink to={`/invoices/${i.id}`}>{i.number}</RecordLink> },
  { key: 'customer', header: 'Cliente', render: (i) => i.customerName },
  { key: 'issueDate', header: 'Emisión', render: (i) => formatBusinessDate(i.issueDate) },
  { key: 'total', header: 'Total', align: 'end', render: (i) => formatMoney(i.total) },
  { key: 'status', header: 'Estado', render: (i) => (
    <>
      <InvoiceStatusBadge status={i.status} paymentStatus={i.paymentStatus} annulled={isAnnulled(i)} />
      {/* Aceptada es lo normal: solo se muestra lo que falta o hay que resolver. */}
      {i.electronicStatus && i.electronicStatus !== 'ACCEPTED' && <> <ElectronicStatusBadge status={i.electronicStatus} /></>}
    </>
  ) },
]

export function InvoicesListRoute() {
  return <InvoicesGuard need="read"><InvoicesListPage /></InvoicesGuard>
}

/** `#facturacion` de la maqueta (pages/facturacion.html): listado paginado y filtrado en el servidor. */
function InvoicesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, canSeeTotals, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetInvoicesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, ...list.filters, from, to,
  })
  // Lo llevan el alta y la ficha para volver al listado con los mismos filtros.
  const fromList: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={INVOICES_TITLE} description={INVOICES_DESCRIPTION}
        actions={<>
          <LinkButton to={QUOTES_PATH}>Cotizaciones</LinkButton>
          <LinkButton to={RECURRING_PATH}>Recurrentes</LinkButton>
          <CreateAction canCreate={canCreate} blockedReason={createBlockedReason} fromList={fromList} />
        </>} />
      {canSeeTotals && <Summary summary={rangeError ? undefined : data?.summary ?? undefined} draftsOnly={list.filters.status === 'DRAFT'} />}
      <ListPanel
        caption="Facturas"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: 'Buscar' }}
        filter={[
          {
            label: 'Estado', value: list.filters.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as InvoiceStatusFilter)),
          },
          {
            label: 'Condición', value: list.filters.paymentCondition ?? '', options: CONDITION_OPTIONS,
            onChange: (value) => list.setFilter('paymentCondition', value === '' ? undefined : (value as PaymentCondition)),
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
        // Sin el "Sin conexión al backend" de la maqueta: solo se avisa cuando los datos son simulados.
        note={featureFlags.mockInvoices && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={COLUMNS}
        rowKey={(i) => i.id}
        actions={(i) => <LinkButton to={`/invoices/${i.id}`} state={fromList}>Ver detalle</LinkButton>}
        data={rangeError ? undefined : data}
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

/**
 * "+ Nueva factura". Con `INVOICES_CREATE` pero sin poder leer clientes o productos, no se ofrece y se explica por qué
 * (el servidor respondería 403 al guardar).
 */
function CreateAction({ canCreate, blockedReason, fromList }: { canCreate: boolean; blockedReason: string | null; fromList: FromList }) {
  if (canCreate) return <LinkButton variant="primary" to="/invoices/new" state={fromList}>+ Nueva factura</LinkButton>
  return blockedReason ? <p className={styles.blocked} role="note">{blockedReason}</p> : null
}

/**
 * Indicadores de **todas** las facturas emitidas del filtro (no solo la página). Los borradores no suman: con
 * `status=DRAFT` llegan en cero, y se muestran atenuados con la nota.
 */
function Summary({ summary, draftsOnly }: { summary: InvoicesTotals | undefined; draftsOnly: boolean }) {
  const money = (value: string | undefined) => value && formatMoney(value)
  return (
    <>
      <div className={draftsOnly ? styles.muted : undefined} aria-describedby={draftsOnly ? 'borradores-no-suman' : undefined}>
        <Indicators items={[
          { label: 'Facturado', value: money(summary?.invoiced) },
          { label: 'Cobrado', value: money(summary?.collected) },
          { label: 'Pendiente', value: money(summary?.outstanding) },
          { label: 'Facturas emitidas', value: summary?.count },
        ]} />
      </div>
      {draftsOnly && <p id="borradores-no-suman" className={styles.note}>{DRAFTS_DONT_COUNT}</p>}
    </>
  )
}
