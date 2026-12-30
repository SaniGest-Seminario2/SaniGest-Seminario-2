import { faChartColumn, faRightLeft } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, PageHeader, type Column } from '@/shared/ui'
import { AccountsModal } from './AccountsModal'
import { useExportMovementsMutation, useGetAccountBalancesQuery, useGetMovementsQuery } from './api/movementsApi'
import { MovementDetailModal } from './MovementDetailModal'
import { MOVEMENTS_TITLE, MOVEMENTS_DESCRIPTION, NEW_LABEL, ACCOUNTS_LABEL, SEARCH_PLACEHOLDER, EMPTY, NO_BALANCE, MOCK_BADGE, EXPORT_LABEL, RANGE_ERROR, FLOW_TITLE } from './model/texts'
import { MovementsCharts } from './MovementsCharts'
import { MovementsGuard } from './MovementsGuard'
import { categoryLabel, conceptLabel } from './model/serverTexts'
import { balanceNotes, methodLabel, registeredToast, signedAmount, VOIDED } from './model/format'
import { useMovementsAccess } from './model/movementsAccess'
import {
  METHOD_LABELS, MOVEMENT_ORIGINS, MOVEMENT_TYPES, ORIGIN_LABELS, TYPE_LABELS,
  type MovementListParams, type MovementOrigin, type MovementRow, type MovementType, type PaymentMethod,
} from './model/types'
import { NewMovementModal } from './NewMovementModal'
import styles from './Movements.module.css'

const t = translator('movements')
const common = translator('common')
const doc = translator('documents')
const NOT_AVAILABLE = t('unavailable')
const PAGE_SIZE = 20
const CATEGORY_MAX = 100

type Filters = { type: MovementType; origin: MovementOrigin; method: PaymentMethod }
/** Payment methods in the order of the mockup's filter. */
const METHOD_FILTERS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly PaymentMethod[]
const FILTERS = { type: MOVEMENT_TYPES, origin: MOVEMENT_ORIGINS, method: METHOD_FILTERS } as const
const DATES = ['from', 'to'] as const

const COLUMNS: readonly Column<MovementRow>[] = [
  { key: 'number', header: doc('reference'), render: (m) => (
    <>
      <span className={styles.nowrap}>{m.number}</span>
      {m.voided && <div><Badge tone="danger">{VOIDED}</Badge></div>}
    </>
  ) },
  { key: 'date', header: doc('date'), render: (m) => formatBusinessDate(m.date) },
  { key: 'concept', header: doc('concept'), render: (m) => conceptLabel(m) },
  { key: 'category', header: t('category'), render: (m) => (m.category === null ? '—' : categoryLabel(m.category)) },
  { key: 'origin', header: doc('origin'), render: (m) => ORIGIN_LABELS[m.origin] },
  { key: 'method', header: t('method'), render: (m) => methodLabel(m) ?? '—' },
  { key: 'amount', header: t('amount'), align: 'end', render: (m) => (
    <span className={m.voided ? styles.voided : styles.nowrap}>{signedAmount(m)}</span>
  ) },
]

export function MovementsRoute() {
  return <MovementsGuard><MovementsPage /></MovementsGuard>
}

/** The category is not a closed list (it comes from the `summary`), so it does not fit in the filters of `useListQueryParams`. */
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

/** View in the URL (`view=flow`), like the filters: it survives reloading and back/forward. Toggling it keeps them. */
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

/** A balance the server cannot calculate (`null`) is said so; it is not calculated here. */
const balanceText = (value: string | null) => (value === null ? NO_BALANCE : formatMoney(value))

/** `#movimientos` of the mockup (pages/movimientos.html). Filters in the URL; indicators and charts, from the `summary`. */
function MovementsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, canExport } = useMovementsAccess()
  const list = useListQueryParams<never, Filters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [category, setCategory] = useCategoryParam()
  const [showFlow, toggleFlow] = useFlowView()
  const [creating, setCreating] = useState(false)
  const [managingAccounts, setManagingAccounts] = useState(false)
  const [detailId, setDetailId] = useState<string | null>(null)
  const [exportMovements, { isLoading: exporting }] = useExportMovementsMutation()
  const [exportError, setExportError] = useState<string | null>(null)
  const [toast, showToast] = useToast()

  const { from, to } = list.dates
  const { type, origin, method } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const params: Omit<MovementListParams, 'page' | 'size'> = { companyId, search: list.q || undefined, from, to, type, origin, method, category }
  // Collections and payments are recorded on other screens: it is always read again on entering.
  const { data, error, isFetching, refetch } = useGetMovementsQuery(
    rangeError ? skipToken : { ...params, page: list.page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  // It only explains what the balances include: if it fails, the `summary`'s amounts are still valid.
  const { data: balances } = useGetAccountBalancesQuery(rangeError ? skipToken : { companyId, from, to }, { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data
  const summary = shown?.summary
  const filtered = list.hasFilters || category !== undefined
  // The chosen one is always offered, even if the rest of the filter no longer includes it.
  const categories = [...new Set([...(summary?.categories ?? []), ...(category ? [category] : [])])]

  async function exportCsv() {
    setExportError(null)
    const result = await exportMovements(params)
    if (result.error) setExportError(getErrorMessage(result.error))
  }

  return (
    <>
      <PageHeader title={MOVEMENTS_TITLE} description={MOVEMENTS_DESCRIPTION}
        actions={(
          <>
            {/* The text is the view it leads to. */}
            <Button variant="secondary" className={styles.viewToggle} onClick={toggleFlow}>
              <FontAwesomeIcon icon={showFlow ? faRightLeft : faChartColumn} aria-hidden="true" />
              {showFlow ? MOVEMENTS_TITLE : FLOW_TITLE}
            </Button>
            {canCreate && <Button variant="secondary" onClick={() => setManagingAccounts(true)}>{ACCOUNTS_LABEL}</Button>}
            {canCreate && <Button onClick={() => setCreating(true)}>{NEW_LABEL}</Button>}
          </>
        )} />
      <Indicators items={[
        { label: t('moneyIn'), value: summary && formatMoney(summary.income) },
        { label: t('moneyOut'), value: summary && formatMoney(summary.expense) },
        { label: t('netFlow'), value: summary && formatMoney(summary.net) },
        { label: t('openingBalance'), value: summary && balanceText(summary.openingBalance) },
        { label: t('closingBalance'), value: summary && balanceText(summary.closingBalance) },
        { label: t('movements'), value: shown && new Intl.NumberFormat(locale).format(shown.totalElements) },
      ]} />
      {summary && balances && balanceNotes(balances, {
        filtered: Boolean(list.q || type || origin || method || category), canManage: canCreate,
      }).map((note) => <p key={note} className={styles.note}>{note}</p>)}
      {!showFlow && (
        <ListPanel
          caption={t('movements')}
          search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: t('searchLabel') }}
          filter={[]}
          extraFilters={(
            <>
              <label>{common('from')} <input type="date" value={from ?? ''} max={to}
                onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
              <label>{common('to')} <input type="date" value={to ?? ''} min={from}
                onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
              <select aria-label={common('type')} value={type ?? ''}
                onChange={(event) => list.setFilter('type', (event.target.value || undefined) as MovementType | undefined)}>
                <option value="">{t('allTypes')}</option>
                {MOVEMENT_TYPES.map((t) => <option key={t} value={t}>{TYPE_LABELS[t]}</option>)}
              </select>
              <select aria-label={doc('origin')} value={origin ?? ''}
                onChange={(event) => list.setFilter('origin', (event.target.value || undefined) as MovementOrigin | undefined)}>
                <option value="">{t('allOrigins')}</option>
                {MOVEMENT_ORIGINS.map((o) => <option key={o} value={o}>{ORIGIN_LABELS[o]}</option>)}
              </select>
              <select aria-label={t('method')} value={method ?? ''}
                onChange={(event) => list.setFilter('method', (event.target.value || undefined) as PaymentMethod | undefined)}>
                <option value="">{t('allMethods')}</option>
                {METHOD_FILTERS.map((m) => <option key={m} value={m}>{METHOD_LABELS[m]}</option>)}
              </select>
              <select aria-label={t('category')} value={category ?? ''} onChange={(event) => setCategory(event.target.value || undefined)}>
                <option value="">{t('allCategories')}</option>
                {categories.map((c) => <option key={c} value={c}>{categoryLabel(c)}</option>)}
              </select>
            </>
          )}
          filterError={rangeError}
          note={featureFlags.mockMovements && <Badge tone="info">{MOCK_BADGE}</Badge>}
          columns={COLUMNS}
          rowKey={(m) => m.id}
          actions={(m) => (
            <ListRowActions>
              <Button variant="secondary" onClick={() => setDetailId(m.id)}>{common('viewDetail')}</Button>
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
          noun={t('noun')}
          footerAction={canExport && (
            <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText={common('exporting')}
              disabled={!shown || shown.totalElements === 0}>{EXPORT_LABEL}</Button>
          )}
        />
      )}
      {exportError && !showFlow && <div className={styles.notice}><Alert variant="error">{exportError}</Alert></div>}
      {showFlow && !summary && (rangeError || error) && (
        <Alert variant="error">
          <p>{rangeError ?? getErrorMessage(error, { 404: NOT_AVAILABLE })}</p>
          {!rangeError && <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>}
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
