import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { CustomerPicker } from '@/features/customers/CustomerPicker'
import { getErrorMessage } from '@/shared/api'
import { useToast } from '@/shared/components/Toast'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetReceivablesQuery } from './api/receivablesApi'
import { InvoiceLink } from './InvoiceLink'
import { AGING_SUMMARY_FIELD, hasBalance } from './model/aging'
import { useReceivablesAccess } from './model/receivablesAccess'
import {
  AGING_BUCKETS, AGING_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS,
  type AgingBucket, type ReceivablesTotals, type ReceivableStatusFilter, type ReceivableSummary,
} from './model/types'
import { overdueText, registeredToast } from './model/texts'
import { ReceivableStatusBadge } from './ReceivableStatusBadge'
import { ReceivablesGuard } from './ReceivablesGuard'
import { ALREADY_PAID, RegisterPaymentModal } from './RegisterPaymentModal'
import styles from './Receivables.module.css'

export const RECEIVABLES_TITLE = 'Cuentas por cobrar'
export const RECEIVABLES_DESCRIPTION = 'Consulta la información de cuentas por cobrar.'
export const MOCK_BADGE = 'Datos de prueba'
export const EMPTY = 'No hay cuentas por cobrar pendientes'
export const NO_RESULTS = 'No hay cuentas por cobrar para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
export const SEARCH_PLACEHOLDER = 'Buscar cliente, factura o NCF'
export const INCLUDE_PAID = 'Incluir pagadas'
const PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de cuentas por cobrar aún no está disponible.'

type Filters = { status: ReceivableStatusFilter; aging: AgingBucket; includePaid: 'true' }
const FILTERS = { status: STATUS_FILTERS, aging: AGING_BUCKETS, includePaid: ['true'] } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: 'Todos' }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const AGING_OPTIONS = [{ value: '', label: 'Toda la antigüedad' }, ...AGING_BUCKETS.map((value) => ({ value, label: AGING_LABELS[value] }))]

export function ReceivablesListRoute() {
  return <ReceivablesGuard><ReceivablesListPage /></ReceivablesGuard>
}

/** `#cobrar` de la maqueta (pages/cobrar.html): listado paginado y filtrado en el servidor. */
function ReceivablesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCollect } = useReceivablesAccess()
  const canPickCustomer = usePermission('CUSTOMERS_READ')
  const location = useLocation()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [customerId, setCustomerId] = useCustomerParam()
  const { from, to } = list.dates
  const { status, aging, includePaid } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetReceivablesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, status, aging, customerId, from, to,
    includePaid: !status && includePaid === 'true',
  })
  const [paying, setPaying] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const fromList: FromList = { from: location.pathname + location.search }

  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'customer', header: 'Cliente', render: (r) => r.customerName },
    {
      key: 'document', header: 'Documento', render: (r) => (
        <><InvoiceLink invoiceId={r.invoiceId} state={fromList}>{r.invoiceNumber}</InvoiceLink><span className={styles.sub}>{r.ncf}</span></>
      ),
    },
    {
      key: 'dueDate', header: 'Vencimiento', render: (r) => (
        <>{formatBusinessDate(r.dueDate)}{r.daysOverdue > 0 && <span className={styles.overdue}>{overdueText(r.daysOverdue)}</span>}</>
      ),
    },
    { key: 'total', header: 'Monto original', render: (r) => formatMoney(r.total) },
    { key: 'balance', header: 'Saldo', render: (r) => formatMoney(r.balance) },
    { key: 'status', header: 'Estado', render: (r) => <ReceivableStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} /> },
  ]

  return (
    <>
      <PageHeader title={RECEIVABLES_TITLE} description={RECEIVABLES_DESCRIPTION} />
      <Summary summary={rangeError ? undefined : data?.summary} aging={aging}
        onAging={(bucket) => list.setFilter('aging', bucket === aging ? undefined : bucket)} />
      <ListPanel
        caption="Cuentas por cobrar"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: 'Buscar' }}
        filter={[
          {
            label: 'Estado', value: status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as ReceivableStatusFilter)),
          },
          {
            label: 'Antigüedad', value: aging ?? '', options: AGING_OPTIONS,
            onChange: (value) => list.setFilter('aging', value === '' ? undefined : (value as AgingBucket)),
          },
        ]}
        extraFilters={(
          <>
            <label className={styles.check}>
              {/* Con un estado elegido no aplica: "Pagada" ya las muestra y los demás las excluyen. */}
              <input type="checkbox" checked={status === 'PAID' || (!status && includePaid === 'true')} disabled={status !== undefined}
                onChange={(event) => list.setFilter('includePaid', event.target.checked ? 'true' : undefined)} />
              {INCLUDE_PAID}
            </label>
            {canPickCustomer && (
              <div className={styles.customerFilter}>
                <CustomerPicker companyId={companyId} value={customerId ?? ''} required={false} emptyLabel="Todos los clientes"
                  currentName={data?.items.find((r) => r.customerId === customerId)?.customerName ?? null}
                  onChange={(id) => setCustomerId(id || undefined)} />
              </div>
            )}
            <label>Desde <input type="date" value={from ?? ''} max={to}
              onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>Hasta <input type="date" value={to ?? ''} min={from}
              onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        // Sin el "Sin conexión al backend" de la maqueta: solo se avisa cuando los datos son simulados.
        note={featureFlags.mockReceivables && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(r) => r.invoiceId}
        actions={(r) => (
          <ListRowActions>
            <LinkButton to={`/receivables/${r.invoiceId}`} state={fromList}>Ver detalle</LinkButton>
            {canCollect && hasBalance(r.balance) && (
              <Button variant="primary" onClick={() => setPaying(r.invoiceId)}>Registrar cobro</Button>
            )}
          </ListRowActions>
        )}
        data={rangeError ? undefined : data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={NO_RESULTS}
        filtered={list.hasFilters || customerId !== undefined}
        showTotal
      />
      <RegisterPaymentModal invoiceId={paying} onClose={() => setPaying(null)} onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      {toast}
    </>
  )
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * `customerId` en la URL. No cabe en `useListQueryParams` (sus filtros son listas cerradas): se lee aparte y, al
 * cambiar, vuelve a la primera página igual que los demás filtros. Un valor que no es UUID se ignora.
 */
function useCustomerParam(): [string | undefined, (id: string | undefined) => void] {
  const [params, setParams] = useSearchParams()
  const raw = params.get('customerId')
  return [raw && UUID.test(raw) ? raw : undefined, (id) => setParams((current) => {
    const next = new URLSearchParams(current)
    if (id) next.set('customerId', id)
    else next.delete('customerId')
    next.delete('page')
    return next
  })]
}

const money = (value: string | undefined) => value && formatMoney(value)

/**
 * Indicadores de **todas** las cuentas del filtro (no solo la página). Los tramos de antigüedad son botones: aplican
 * ese filtro (y lo quitan si ya estaba).
 */
function Summary({ summary, aging, onAging }: {
  summary: ReceivablesTotals | undefined; aging: AgingBucket | undefined; onAging: (bucket: AgingBucket) => void
}) {
  const overdue = summary && hasBalance(summary.overdue)
  const tramo = (bucket: Exclude<AgingBucket, 'CURRENT'>) => (
    <button key={bucket} type="button" aria-pressed={aging === bucket} onClick={() => onAging(bucket)}>
      <small>{AGING_LABELS[bucket]}</small>
      <strong>{money(summary?.[AGING_SUMMARY_FIELD[bucket]]) ?? '—'}</strong>
    </button>
  )
  return (
    <div className={styles.summary} role="group" aria-label="Indicadores">
      <div><small>Saldo pendiente</small><strong>{money(summary?.outstanding) ?? '—'}</strong></div>
      <div><small>Vencido</small><strong className={overdue ? styles.danger : undefined}>{money(summary?.overdue) ?? '—'}</strong></div>
      <button type="button" aria-pressed={aging === 'CURRENT'} onClick={() => onAging('CURRENT')}>
        <small>Por vencer</small>
        <strong>{money(summary?.current) ?? '—'}</strong>
      </button>
      {tramo('D1_30')}
      {tramo('D31_60')}
      {tramo('D61_90')}
      {tramo('D90_PLUS')}
      <div><small>Cobrado en el período</small><strong>{money(summary?.collectedInRange) ?? '—'}</strong></div>
    </div>
  )
}
