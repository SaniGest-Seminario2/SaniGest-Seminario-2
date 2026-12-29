import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { CustomerPicker } from '@/features/customers/CustomerPicker'
import { getErrorMessage } from '@/shared/api'
import { useToast } from '@/shared/components/Toast'
import { RecordLink } from '@/shared/components/RecordLink'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetReceivablesQuery } from './api/receivablesApi'
import { AgingIndicators } from '@/features/shared-ledger/AgingIndicators'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { IMPORT_OPENING, OPENING_BALANCE } from '@/features/shared-ledger/model/openingBalance'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { useUuidParam } from '@/features/shared-ledger/useUuidParam'
import { AutomaticReminders } from './AutomaticReminders'
import { InvoiceLink } from './InvoiceLink'
import { hasBalance } from './model/aging'
import { useReceivablesAccess } from './model/receivablesAccess'
import {
  AGING_BUCKETS, AGING_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS,
  type AgingBucket, type ReceivableStatusFilter, type ReceivableSummary,
} from './model/types'
import { overdueText, registeredToast } from './model/texts'
import { ReceivablesGuard } from './ReceivablesGuard'
import { ALREADY_PAID, RegisterPaymentModal } from './RegisterPaymentModal'
import styles from '@/features/shared-ledger/Ledger.module.css'

export const RECEIVABLES_TITLE = 'Cuentas por cobrar'
export const RECEIVABLES_DESCRIPTION = 'Quién te debe, cuánto y desde cuándo. Registra aquí transferencias, cheques y retenciones.'
export const MOCK_BADGE = 'Datos de prueba'
export const EMPTY = 'No hay cuentas por cobrar pendientes'
export const NO_RESULTS = 'No hay cuentas por cobrar para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
export const SEARCH_PLACEHOLDER = 'Buscar cliente, factura o NCF'
export const INCLUDE_PAID = 'Incluir pagadas'
const PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de cuentas por cobrar no está disponible en este momento.'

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
  const { canCollect, canImport, canManage } = useReceivablesAccess()
  const canPickCustomer = usePermission('CUSTOMERS_READ')
  const location = useLocation()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [customerId, setCustomerId] = useUuidParam('customerId')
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
    { key: 'customer', header: 'Cliente', render: (r) => <RecordLink to={`/receivables/${r.invoiceId}`}>{r.customerName}</RecordLink> },
    {
      key: 'document', header: 'Documento', render: (r) => (
        <>
          {r.openingBalance ? r.invoiceNumber : <InvoiceLink invoiceId={r.invoiceId} state={fromList}>{r.invoiceNumber}</InvoiceLink>}
          <span className={styles.sub}>{r.openingBalance ? OPENING_BALANCE : r.ncf}</span>
        </>
      ),
    },
    {
      key: 'dueDate', header: 'Vencimiento', render: (r) => (
        <>{formatBusinessDate(r.dueDate)}{r.daysOverdue > 0 && <span className={styles.overdue}>{overdueText(r.daysOverdue)}</span>}</>
      ),
    },
    { key: 'total', header: 'Monto original', align: 'end', render: (r) => formatMoney(r.total) },
    { key: 'balance', header: 'Saldo', align: 'end', render: (r) => formatMoney(r.balance) },
    { key: 'status', header: 'Estado', render: (r) => <LedgerStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} annulled={isAnnulled(r)} /> },
  ]

  return (
    <>
      <PageHeader title={RECEIVABLES_TITLE} description={RECEIVABLES_DESCRIPTION}
        actions={(
          <>
            {canImport && <LinkButton to="/receivables/import" state={fromList}>{IMPORT_OPENING}</LinkButton>}
            {canManage && <AutomaticReminders companyId={companyId} onSaved={showToast} />}
            <LinkButton to="/receivables/by-customer">Antigüedad por cliente</LinkButton>
          </>
        )} />
      <AgingIndicators summary={rangeError ? undefined : data?.summary} paidLabel="Cobrado en el período"
        paidInRange={rangeError ? undefined : data?.summary.collectedInRange} aging={aging}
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
