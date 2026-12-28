import { useState } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { CustomerPicker } from '@/features/customers/CustomerPicker'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { useUuidParam } from '@/features/shared-ledger/useUuidParam'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Badge, Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { salesApi, useGetSalesQuery } from './api/salesApi'
import { collectSales, CSV_PAGE_SIZE, downloadCsv, salesCsv, tooManyRows } from './model/csv'
import { DEFAULT_PERIOD, PERIOD_LABELS, PERIODS, periodOf, periodRange, type Period } from './model/period'
import { useSalesAccess } from './model/salesAccess'
import {
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, PAYMENT_STATUS_LABELS, PAYMENT_STATUSES,
  type PaymentCondition, type PaymentStatus, type Sale, type SalesListParams,
} from './model/types'
import { SalesGuard } from './SalesGuard'
import ledger from '@/features/shared-ledger/Ledger.module.css'
import styles from './Sales.module.css'

export const SALES_TITLE = 'Ventas'
export const SALES_DESCRIPTION = 'Consulta las ventas facturadas, independientemente de su cobro.'
export const SEARCH_PLACEHOLDER = 'Buscar cliente o factura'
export const EMPTY = 'Sin ventas para mostrar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
export const MOCK_BADGE = 'Datos de prueba'
export const EXPORT_LABEL = 'Exportar CSV'
export const EXPORT_FAILED = 'No se pudo exportar. Inténtalo de nuevo.'
const CUSTOM_PERIOD = 'Personalizado'
const NOT_AVAILABLE = 'El listado de ventas no está disponible en este momento.'
const PAGE_SIZE = 20

type Filters = { paymentCondition: PaymentCondition; paymentStatus: PaymentStatus }
const FILTERS = { paymentCondition: PAYMENT_CONDITIONS, paymentStatus: PAYMENT_STATUSES } as const
const DATES = ['from', 'to'] as const

export function SalesListRoute() {
  return <SalesGuard><SalesListPage /></SalesGuard>
}

/**
 * `#ventas` de la maqueta (pages/ventas.html): facturas emitidas, cobradas o no. Solo lectura. Filtros en la URL; sin
 * `from` ni `to` el período es el mes en curso. Los indicadores son el `summary` del servidor, nunca un cálculo local.
 */
function SalesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const dispatch = useAppDispatch()
  const { canOpenInvoice, canExport } = useSalesAccess()
  const canPickCustomer = usePermission('CUSTOMERS_READ')
  const location = useLocation()
  const [, setParams] = useSearchParams()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [customerId, setCustomerId] = useUuidParam('customerId')
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)

  const now = new Date()
  const usingDefault = list.dates.from === undefined && list.dates.to === undefined
  const { from, to } = usingDefault ? periodRange(DEFAULT_PERIOD, now) : list.dates
  const period = periodOf({ from, to }, now)
  const { paymentCondition, paymentStatus } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const params: Omit<SalesListParams, 'page' | 'size'> = {
    companyId, search: list.q || undefined, from, to, paymentCondition, paymentStatus, customerId,
  }
  const { data, error, isFetching, refetch } = useGetSalesQuery(
    { ...params, page: list.page, size: PAGE_SIZE },
    { skip: Boolean(rangeError) },
  )
  const shown = rangeError ? undefined : data
  const fromList: FromList = { from: location.pathname + location.search }

  /** Ambos límites a la vez (dos `setDate` seguidos se pisarían). */
  const setRange = (range: { from?: string; to?: string }) => setParams((current) => {
    const next = new URLSearchParams(current)
    for (const key of DATES) {
      const value = range[key]
      if (value) next.set(key, value)
      else next.delete(key)
    }
    next.delete('page')
    return next
  })
  // Al cambiar un límite se conserva el otro, aunque fuera el del período por defecto.
  const setBound = (name: 'from' | 'to', value: string) => setRange({ from, to, [name]: value || undefined })

  async function exportCsv() {
    setExporting(true)
    setExportError(null)
    try {
      const result = await collectSales((page) =>
        dispatch(salesApi.endpoints.getSales.initiate({ ...params, page, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap())
      if (!result.ok) setExportError(tooManyRows(result.total))
      else downloadCsv(`ventas_${from ?? 'inicio'}_${to ?? 'hoy'}.csv`, salesCsv(result.rows))
    } catch {
      setExportError(EXPORT_FAILED)
    } finally {
      setExporting(false)
    }
  }

  const columns: readonly Column<Sale>[] = [
    { key: 'invoice', header: 'Factura', render: (s) => <>{s.number}<span className={ledger.sub}>{s.ncf}</span></> },
    { key: 'customer', header: 'Cliente', render: (s) => s.customerName },
    { key: 'date', header: 'Fecha', render: (s) => formatBusinessDate(s.issueDate) },
    { key: 'condition', header: 'Condición', render: (s) => PAYMENT_CONDITION_LABELS[s.paymentCondition] },
    { key: 'total', header: 'Total', align: 'end', render: (s) => formatMoney(s.total) },
    { key: 'status', header: 'Estado de pago', render: (s) => <LedgerStatusBadge paymentStatus={s.paymentStatus} daysOverdue={0} annulled={isAnnulled(s)} /> },
  ]
  const summary = shown?.summary

  return (
    <>
      <PageHeader title={SALES_TITLE} description={SALES_DESCRIPTION} />
      <Indicators items={[
        { label: 'Total vendido', value: summary && formatMoney(summary.total) },
        { label: 'Contado', value: summary && formatMoney(summary.cash) },
        { label: 'Crédito', value: summary && formatMoney(summary.credit) },
        { label: 'Operaciones', value: summary && new Intl.NumberFormat('es-DO').format(summary.count) },
        { label: 'Ticket promedio', value: summary && formatMoney(summary.averageTicket) },
        { label: 'Saldo pendiente', value: summary && formatMoney(summary.outstanding) },
      ]} />
      <ListPanel
        caption="Ventas"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: 'Buscar venta' }}
        filter={[]}
        extraFilters={(
          <>
            <select aria-label="Período" value={period ?? ''}
              onChange={(event) => event.target.value && setRange(periodRange(event.target.value as Period, new Date()))}>
              {period === null && <option value="">{CUSTOM_PERIOD}</option>}
              {PERIODS.map((p) => <option key={p} value={p}>{PERIOD_LABELS[p]}</option>)}
            </select>
            <label>Desde <input type="date" value={from ?? ''} max={to} onChange={(event) => setBound('from', event.target.value)} /></label>
            <label>Hasta <input type="date" value={to ?? ''} min={from} onChange={(event) => setBound('to', event.target.value)} /></label>
            <select aria-label="Condición de pago" value={paymentCondition ?? ''}
              onChange={(event) => list.setFilter('paymentCondition', (event.target.value || undefined) as PaymentCondition | undefined)}>
              <option value="">Todas las condiciones</option>
              {PAYMENT_CONDITIONS.map((c) => <option key={c} value={c}>{PAYMENT_CONDITION_LABELS[c]}</option>)}
            </select>
            <select aria-label="Estado de pago" value={paymentStatus ?? ''}
              onChange={(event) => list.setFilter('paymentStatus', (event.target.value || undefined) as PaymentStatus | undefined)}>
              <option value="">Todos los estados</option>
              {PAYMENT_STATUSES.map((s) => <option key={s} value={s}>{PAYMENT_STATUS_LABELS[s]}</option>)}
            </select>
            {canPickCustomer && (
              <div className={ledger.customerFilter}>
                <CustomerPicker companyId={companyId} value={customerId ?? ''} required={false} emptyLabel="Todos los clientes"
                  currentName={data?.items.find((s) => s.customerId === customerId)?.customerName ?? null}
                  onChange={(id) => setCustomerId(id || undefined)} />
              </div>
            )}
            {canExport && (
              <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText="Exportando…"
                disabled={Boolean(rangeError) || !shown || shown.totalElements === 0}>{EXPORT_LABEL}</Button>
            )}
          </>
        )}
        filterError={rangeError}
        note={featureFlags.mockSales && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(s) => s.invoiceId}
        actions={(s) => (
          <ListRowActions>
            {/* Con la ficha de la factura disponible no se duplica: se abre esa; si no, la ficha propia de la venta. */}
            <LinkButton to={canOpenInvoice ? `/invoices/${s.invoiceId}` : `/sales/${s.invoiceId}`} state={fromList}>Ver detalle</LinkButton>
          </ListRowActions>
        )}
        data={shown}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={EMPTY}
        filtered
        showTotal
      />
      {exportError && <div className={styles.notice}><Alert variant="error">{exportError}</Alert></div>}
    </>
  )
}
