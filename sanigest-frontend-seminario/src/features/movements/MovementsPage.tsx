import { faChartColumn, faRightLeft } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { collectPages, CSV_PAGE_SIZE, downloadCsv } from '@/shared/lib/csv'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, PageHeader, type Column } from '@/shared/ui'
import { AccountsModal } from './AccountsModal'
import { movementsApi, useGetAccountBalancesQuery, useGetMovementsQuery } from './api/movementsApi'
import { MovementDetailModal } from './MovementDetailModal'
import { FLOW_TITLE, MovementsCharts } from './MovementsCharts'
import { MovementsGuard } from './MovementsGuard'
import { CSV_FILE, movementsCsv, tooManyRows } from './model/csv'
import { balanceNotes, methodLabel, registeredToast, signedAmount } from './model/format'
import { useMovementsAccess } from './model/movementsAccess'
import {
  METHOD_LABELS, MOVEMENT_ORIGINS, MOVEMENT_TYPES, ORIGIN_LABELS, TYPE_LABELS,
  type MovementListParams, type MovementOrigin, type MovementRow, type MovementType, type PaymentMethod,
} from './model/types'
import { NewMovementModal } from './NewMovementModal'
import styles from './Movements.module.css'

export const MOVEMENTS_TITLE = 'Ingresos y egresos'
export const MOVEMENTS_DESCRIPTION = 'Consulta las entradas y salidas efectivas de dinero.'
export const NEW_LABEL = '+ Nuevo movimiento'
export const ACCOUNTS_LABEL = 'Cuentas'
export const SEARCH_PLACEHOLDER = 'Buscar concepto o referencia'
export const EMPTY = 'No hay movimientos para mostrar.'
export const NO_BALANCE = 'Sin datos'
export const MOCK_BADGE = 'Datos de prueba'
export const EXPORT_LABEL = 'Exportar CSV'
export const EXPORT_FAILED = 'No se pudo exportar. Inténtalo de nuevo.'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
const NOT_AVAILABLE = 'El listado de ingresos y egresos aún no está disponible.'
const PAGE_SIZE = 20
const CATEGORY_MAX = 100

type Filters = { type: MovementType; origin: MovementOrigin; method: PaymentMethod }
/** Medios en el orden del filtro de la maqueta. */
const METHOD_FILTERS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly PaymentMethod[]
const FILTERS = { type: MOVEMENT_TYPES, origin: MOVEMENT_ORIGINS, method: METHOD_FILTERS } as const
const DATES = ['from', 'to'] as const

const COLUMNS: readonly Column<MovementRow>[] = [
  { key: 'number', header: 'Referencia', render: (m) => <span className={styles.nowrap}>{m.number}</span> },
  { key: 'date', header: 'Fecha', render: (m) => formatBusinessDate(m.date) },
  { key: 'concept', header: 'Concepto', render: (m) => m.concept },
  { key: 'category', header: 'Categoría', render: (m) => m.category ?? '—' },
  { key: 'origin', header: 'Origen', render: (m) => ORIGIN_LABELS[m.origin] },
  { key: 'method', header: 'Medio', render: (m) => methodLabel(m) ?? '—' },
  { key: 'amount', header: 'Importe', render: (m) => <span className={styles.nowrap}>{signedAmount(m)}</span> },
]

export function MovementsRoute() {
  return <MovementsGuard><MovementsPage /></MovementsGuard>
}

/** La categoría no es una lista cerrada (sale del `summary`), así que no cabe en los filtros de `useListQueryParams`. */
function useCategoryParam(): [string | undefined, (value: string | undefined) => void] {
  const [params, setParams] = useSearchParams()
  const value = params.get('category')?.trim().slice(0, CATEGORY_MAX) || undefined
  return [value, (next) => setParams((current) => {
    const updated = new URLSearchParams(current)
    if (next) updated.set('category', next)
    else updated.delete('category')
    updated.delete('page')
    return updated
  })]
}

/** Vista en la URL (`view=flow`), como los filtros: sobrevive al recargar y a atrás/adelante. Alternarla los conserva. */
function useFlowView(): [boolean, () => void] {
  const [params, setParams] = useSearchParams()
  const showFlow = params.get('view') === 'flow'
  return [showFlow, () => setParams((current) => {
    const updated = new URLSearchParams(current)
    if (showFlow) updated.delete('view')
    else updated.set('view', 'flow')
    return updated
  })]
}

/** Un saldo que el servidor no puede calcular (`null`) se dice; no se calcula aquí. */
const balanceText = (value: string | null) => (value === null ? NO_BALANCE : formatMoney(value))

/** `#movimientos` de la maqueta (pages/movimientos.html). Filtros en la URL; indicadores y gráficos, del `summary`. */
function MovementsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const dispatch = useAppDispatch()
  const { canCreate, canExport } = useMovementsAccess()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [category, setCategory] = useCategoryParam()
  const [showFlow, toggleFlow] = useFlowView()
  const [creating, setCreating] = useState(false)
  const [managingAccounts, setManagingAccounts] = useState(false)
  const [detailId, setDetailId] = useState<string | null>(null)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)
  const [toast, showToast] = useToast()

  const { from, to } = list.dates
  const { type, origin, method } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const params: Omit<MovementListParams, 'page' | 'size'> = { companyId, search: list.q || undefined, from, to, type, origin, method, category }
  // Los cobros y pagos se registran en otras pantallas: al entrar siempre se relee.
  const { data, error, isFetching, refetch } = useGetMovementsQuery(
    rangeError ? skipToken : { ...params, page: list.page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  // Solo explica qué incluyen los saldos: si falla, los importes del `summary` siguen siendo válidos.
  const { data: balances } = useGetAccountBalancesQuery(rangeError ? skipToken : { companyId, from, to }, { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data
  const summary = shown?.summary
  const filtered = list.hasFilters || category !== undefined
  // La elegida se ofrece siempre, aunque el resto del filtro ya no la incluya.
  const categories = [...new Set([...(summary?.categories ?? []), ...(category ? [category] : [])])]

  async function exportCsv() {
    setExporting(true)
    setExportError(null)
    try {
      const result = await collectPages((page) =>
        dispatch(movementsApi.endpoints.getMovements.initiate({ ...params, page, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap())
      if (!result.ok) setExportError(tooManyRows(result.total))
      else downloadCsv(CSV_FILE, movementsCsv(result.rows))
    } catch {
      setExportError(EXPORT_FAILED)
    } finally {
      setExporting(false)
    }
  }

  return (
    <>
      <PageHeader title={MOVEMENTS_TITLE} description={MOVEMENTS_DESCRIPTION}
        actions={(
          <>
            {/* El texto es la vista a la que lleva. */}
            <Button variant="secondary" className={styles.viewToggle} onClick={toggleFlow}>
              <FontAwesomeIcon icon={showFlow ? faRightLeft : faChartColumn} aria-hidden="true" />
              {showFlow ? MOVEMENTS_TITLE : FLOW_TITLE}
            </Button>
            {canCreate && <Button variant="secondary" onClick={() => setManagingAccounts(true)}>{ACCOUNTS_LABEL}</Button>}
            {canCreate && <Button onClick={() => setCreating(true)}>{NEW_LABEL}</Button>}
          </>
        )} />
      <Indicators items={[
        { label: 'Entradas', value: summary && formatMoney(summary.income) },
        { label: 'Salidas', value: summary && formatMoney(summary.expense) },
        { label: 'Flujo neto', value: summary && formatMoney(summary.net) },
        { label: 'Saldo inicial', value: summary && balanceText(summary.openingBalance) },
        { label: 'Saldo final', value: summary && balanceText(summary.closingBalance) },
        { label: 'Movimientos', value: shown && new Intl.NumberFormat('es-DO').format(shown.totalElements) },
      ]} />
      {summary && balances && balanceNotes(balances, {
        filtered: Boolean(list.q || type || origin || method || category), canManage: canCreate,
      }).map((note) => <p key={note} className={styles.note}>{note}</p>)}
      {!showFlow && (
        <ListPanel
          caption="Movimientos"
          search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: 'Buscar movimiento' }}
          filter={[]}
          extraFilters={(
            <>
              <label>Desde <input type="date" value={from ?? ''} max={to}
                onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
              <label>Hasta <input type="date" value={to ?? ''} min={from}
                onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
              <select aria-label="Tipo" value={type ?? ''}
                onChange={(event) => list.setFilter('type', (event.target.value || undefined) as MovementType | undefined)}>
                <option value="">Todos los tipos</option>
                {MOVEMENT_TYPES.map((t) => <option key={t} value={t}>{TYPE_LABELS[t]}</option>)}
              </select>
              <select aria-label="Origen" value={origin ?? ''}
                onChange={(event) => list.setFilter('origin', (event.target.value || undefined) as MovementOrigin | undefined)}>
                <option value="">Todos los orígenes</option>
                {MOVEMENT_ORIGINS.map((o) => <option key={o} value={o}>{ORIGIN_LABELS[o]}</option>)}
              </select>
              <select aria-label="Medio" value={method ?? ''}
                onChange={(event) => list.setFilter('method', (event.target.value || undefined) as PaymentMethod | undefined)}>
                <option value="">Todos los medios</option>
                {METHOD_FILTERS.map((m) => <option key={m} value={m}>{METHOD_LABELS[m]}</option>)}
              </select>
              <select aria-label="Categoría" value={category ?? ''} onChange={(event) => setCategory(event.target.value || undefined)}>
                <option value="">Todas las categorías</option>
                {categories.map((c) => <option key={c} value={c}>{c}</option>)}
              </select>
            </>
          )}
          filterError={rangeError}
          note={featureFlags.mockMovements && <Badge tone="info">{MOCK_BADGE}</Badge>}
          columns={COLUMNS}
          rowKey={(m) => m.id}
          actions={(m) => (
            <ListRowActions>
              <Button variant="secondary" onClick={() => setDetailId(m.id)}>Ver detalle</Button>
            </ListRowActions>
          )}
          data={shown}
          loading={isFetching}
          errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
          onRetry={() => void refetch()}
          onPageChange={list.setPage}
          emptyText={EMPTY}
          noResultsText={EMPTY}
          filtered={filtered}
          noun="movimientos"
          footerAction={canExport && (
            <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText="Exportando…"
              disabled={!shown || shown.totalElements === 0}>{EXPORT_LABEL}</Button>
          )}
        />
      )}
      {exportError && !showFlow && <div className={styles.notice}><Alert variant="error">{exportError}</Alert></div>}
      {showFlow && !summary && (rangeError || error) && (
        <Alert variant="error">
          <p>{rangeError ?? getErrorMessage(error, { 404: NOT_AVAILABLE })}</p>
          {!rangeError && <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>}
        </Alert>
      )}
      {showFlow && summary && <MovementsCharts summary={summary} filtered={filtered} />}
      <NewMovementModal open={creating} onClose={() => setCreating(false)} onRegistered={(number) => showToast(registeredToast(number))} />
      <AccountsModal open={managingAccounts} onClose={() => setManagingAccounts(false)} />
      <MovementDetailModal id={detailId} onClose={() => setDetailId(null)} />
      {toast}
    </>
  )
}
