import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { SupplierPicker } from '@/features/products/SupplierPicker'
import { PURCHASE_TYPE_LABELS, PURCHASE_TYPES, type PurchaseType } from '@/features/purchases/model/types'
import { AgingIndicators } from '@/features/shared-ledger/AgingIndicators'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { hasBalance } from '@/features/shared-ledger/model/aging'
import { IMPORT_OPENING, OPENING_BALANCE } from '@/features/shared-ledger/model/openingBalance'
import { overdueText } from '@/features/shared-ledger/model/texts'
import {
  AGING_BUCKETS, AGING_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS, type AgingBucket, type LedgerStatusFilter,
} from '@/features/shared-ledger/model/types'
import { useUuidParam } from '@/features/shared-ledger/useUuidParam'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { getErrorMessage } from '@/shared/api'
import { RecordLink } from '@/shared/components/RecordLink'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetPayablesQuery } from './api/payablesApi'
import { usePayablesAccess } from './model/payablesAccess'
import { conceptText, registeredToast } from './model/texts'
import type { PayableSummary } from './model/types'
import { PayablesGuard } from './PayablesGuard'
import { PurchaseLink } from './PurchaseLink'
import { ALREADY_PAID, PAY_TITLE, RegisterSupplierPaymentModal } from './RegisterSupplierPaymentModal'

export const PAYABLES_TITLE = 'Cuentas por pagar'
export const PAYABLES_DESCRIPTION = 'A quién le debes, cuánto y cuándo vence. Registra aquí los pagos a proveedores.'
export const MOCK_BADGE = 'Datos de prueba'
export const EMPTY = 'No hay cuentas por pagar pendientes'
export const NO_RESULTS = 'No hay cuentas por pagar para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
export const SEARCH_PLACEHOLDER = 'Buscar proveedor, documento o concepto'
export const INCLUDE_PAID = 'Incluir pagadas'
const PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de cuentas por pagar no está disponible en este momento.'

type Filters = { status: LedgerStatusFilter; aging: AgingBucket; type: PurchaseType; includePaid: 'true' }
const FILTERS = { status: STATUS_FILTERS, aging: AGING_BUCKETS, type: PURCHASE_TYPES, includePaid: ['true'] } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: 'Todos' }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const AGING_OPTIONS = [{ value: '', label: 'Toda la antigüedad' }, ...AGING_BUCKETS.map((value) => ({ value, label: AGING_LABELS[value] }))]

export function PayablesListRoute() {
  return <PayablesGuard><PayablesListPage /></PayablesGuard>
}

/** `#pagar` de la maqueta (pages/pagar.html): listado paginado y filtrado en el servidor, como Cuentas por cobrar. */
function PayablesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canPay, readableTypes } = usePayablesAccess()
  const { canRead: canPickSupplier } = useSuppliersAccess()
  const location = useLocation()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [supplierId, setSupplierId] = useUuidParam('supplierId')
  const { from, to } = list.dates
  const { status, aging, includePaid } = list.filters
  // Un tipo que no puede leer (p. ej. de un enlace ajeno) se ignora: el servidor no le daría esas filas.
  const type = list.filters.type && readableTypes.includes(list.filters.type) ? list.filters.type : undefined
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetPayablesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, status, aging, type, supplierId, from, to,
    includePaid: !status && includePaid === 'true',
  })
  const [paying, setPaying] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const fromList: FromList = { from: location.pathname + location.search }
  const typeOptions = [{ value: '', label: 'Todos los tipos' }, ...readableTypes.map((value) => ({ value, label: PURCHASE_TYPE_LABELS[value] }))]

  const columns: readonly Column<PayableSummary>[] = [
    { key: 'supplier', header: 'Proveedor', render: (p) => <RecordLink to={`/payables/${p.purchaseId}`}>{p.supplierName}</RecordLink> },
    {
      key: 'concept', header: 'Concepto', render: (p) => (
        <>
          {p.openingBalance ? OPENING_BALANCE : conceptText(p.concept, p.lineCount)}
          <span className={styles.sub}>
            {p.openingBalance ? p.purchaseNumber
              : <PurchaseLink purchaseId={p.purchaseId} type={p.type} state={fromList}>{p.purchaseNumber}</PurchaseLink>}
            {p.supplierInvoiceNumber && <> · {p.supplierInvoiceNumber}</>}
          </span>
        </>
      ),
    },
    {
      key: 'dueDate', header: 'Vencimiento', render: (p) => (
        <>{formatBusinessDate(p.dueDate)}{p.daysOverdue > 0 && <span className={styles.overdue}>{overdueText(p.daysOverdue)}</span>}</>
      ),
    },
    { key: 'total', header: 'Monto original', align: 'end', render: (p) => formatMoney(p.total) },
    { key: 'balance', header: 'Saldo', align: 'end', render: (p) => formatMoney(p.balance) },
    { key: 'status', header: 'Estado', render: (p) => <LedgerStatusBadge paymentStatus={p.paymentStatus} daysOverdue={p.daysOverdue} /> },
  ]

  return (
    <>
      <PageHeader title={PAYABLES_TITLE} description={PAYABLES_DESCRIPTION}
        actions={(
          <>
            {canPay && <LinkButton to="/payables/import" state={fromList}>{IMPORT_OPENING}</LinkButton>}
            <LinkButton to="/payables/by-supplier">Antigüedad por proveedor</LinkButton>
          </>
        )} />
      <AgingIndicators summary={rangeError ? undefined : data?.summary} paidLabel="Pagado en el período"
        paidInRange={rangeError ? undefined : data?.summary.paidInRange} aging={aging}
        onAging={(bucket) => list.setFilter('aging', bucket === aging ? undefined : bucket)} />
      <ListPanel
        caption="Cuentas por pagar"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: 'Buscar' }}
        filter={[
          {
            label: 'Estado', value: status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as LedgerStatusFilter)),
          },
          {
            label: 'Antigüedad', value: aging ?? '', options: AGING_OPTIONS,
            onChange: (value) => list.setFilter('aging', value === '' ? undefined : (value as AgingBucket)),
          },
          {
            label: 'Tipo', value: type ?? '', options: typeOptions,
            onChange: (value) => list.setFilter('type', value === '' ? undefined : (value as PurchaseType)),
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
            {canPickSupplier && (
              <div className={styles.customerFilter}>
                <SupplierPicker companyId={companyId} value={supplierId ?? ''} label="Proveedor" emptyLabel="Todos los proveedores"
                  currentName={data?.items.find((p) => p.supplierId === supplierId)?.supplierName ?? null}
                  onChange={(id) => setSupplierId(id || undefined)} />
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
        note={featureFlags.mockPayables && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(p) => p.purchaseId}
        actions={(p) => (
          <ListRowActions>
            <LinkButton to={`/payables/${p.purchaseId}`} state={fromList}>Ver detalle</LinkButton>
            {canPay && hasBalance(p.balance) && (
              <Button variant="primary" onClick={() => setPaying(p.purchaseId)}>{PAY_TITLE}</Button>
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
        filtered={list.hasFilters || supplierId !== undefined}
        showTotal
      />
      <RegisterSupplierPaymentModal purchaseId={paying} onClose={() => setPaying(null)} onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      {toast}
    </>
  )
}
