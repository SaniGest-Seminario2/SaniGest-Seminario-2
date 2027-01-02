import { faChartColumn, faRightLeft } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, PageHeader, type Column } from '@/components/ui'
import { AccountsModal } from '@/components/movements/AccountsModal'
import { useExportMovementsMutation, useGetMovementsQuery } from '@/apis/movements/movementsApi'
import { useGetAccountBalancesQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { MovementDetailModal } from '@/components/movements/MovementDetailModal'
import { MOVEMENTS_TITLE, MOVEMENTS_DESCRIPTION, NEW_LABEL, ACCOUNTS_LABEL, SEARCH_PLACEHOLDER, EMPTY, NO_BALANCE, MOCK_BADGE, EXPORT_LABEL, RANGE_ERROR, FLOW_TITLE } from '@/constants/movements'
import { MovementsCharts } from '@/components/movements/MovementsCharts'
import { MovementsGuard } from '@/components/movements/MovementsGuard'
import { categoryLabel, conceptLabel } from '@/services/movements/labels'
import { balanceNotes, methodLabel, registeredToast, signedAmount, VOIDED } from '@/services/movements/format'
import { useMovementsAccess } from '@/hooks/access/movementsAccess'
import {
  METHOD_LABELS, MOVEMENT_CATEGORIES, MOVEMENT_ORIGINS, MOVEMENT_TYPES, ORIGIN_LABELS, TYPE_LABELS,
  type MovementCategory, type MovementListParams, type MovementOrigin, type MovementRow, type MovementType, type PaymentMethod,
} from '@/types/movements'
import { NewMovementModal } from '@/components/movements/NewMovementModal'
import styles from '@/components/movements/Movements.module.css'

const t = translator('movements')
const common = translator('common')
const doc = translator('documents')
const NOT_AVAILABLE = t('unavailable')

type MovementFilters = { type: MovementType; origin: MovementOrigin; method: PaymentMethod; category: MovementCategory }
/** Payment methods in the order of the mockup's filter. */
const METHOD_FILTERS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly PaymentMethod[]
const FILTERS = { type: MOVEMENT_TYPES, origin: MOVEMENT_ORIGINS, method: METHOD_FILTERS, category: MOVEMENT_CATEGORIES } as const
const DATES = ['from', 'to'] as const

const COLUMNS: readonly Column<MovementRow>[] = [
  { key: 'number', header: doc('reference'), render: (movement) => (
    <>
      <span className={styles.nowrap}>{movement.number}</span>
      {movement.voided && <div><Badge tone="danger">{VOIDED}</Badge></div>}
    </>
  ) },
  { key: 'date', header: doc('date'), render: (movement) => formatBusinessDate(movement.date) },
  { key: 'concept', header: doc('concept'), render: (movement) => conceptLabel(movement) },
  { key: 'category', header: t('category'), render: (movement) => (movement.category === null ? '—' : categoryLabel(movement.category)) },
  { key: 'origin', header: doc('origin'), render: (movement) => ORIGIN_LABELS[movement.origin] },
  { key: 'method', header: t('method'), render: (movement) => methodLabel(movement) ?? '—' },
  { key: 'amount', header: t('amount'), align: 'end', render: (movement) => (
    <span className={movement.voided ? styles.voided : styles.nowrap}>{signedAmount(movement)}</span>
  ) },
]

export function MovementsRoute() {
  return <MovementsGuard><MovementsPage /></MovementsGuard>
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
  const companyId = useActiveCompanyId() as number
  const { canCreate, canExport } = useMovementsAccess()
  const list = useListQueryParams<never, MovementFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [showFlow, toggleFlow] = useFlowView()
  const [creating, setCreating] = useState(false)
  const [managingAccounts, setManagingAccounts] = useState(false)
  const [detailId, setDetailId] = useState<string | null>(null)
  const [exportMovements, { isLoading: exporting }] = useExportMovementsMutation()
  const [exportError, setExportError] = useState<string | null>(null)
  const [toast, showToast] = useToast()

  const { from, to } = list.dates
  const { type, origin, method, category } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const params: Omit<MovementListParams, 'page' | 'size'> = { companyId, search: list.q || undefined, from, to, type, origin, method, category }
  // Collections and payments are recorded on other screens: it is always read again on entering.
  const { data, error, isFetching, refetch } = useGetMovementsQuery(
    rangeError ? skipToken : { ...params, page: list.page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  // It only explains what the balances include: if it fails, the `summary`'s amounts are still valid.
  const { data: balances } = useGetAccountBalancesQuery(rangeError ? skipToken : { companyId, from, to }, { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data
  const summary = shown?.summary
  const filtered = list.hasFilters
  // The chosen one is always offered, even if the rest of the filter no longer includes it.
  const categories = [...new Set([...(summary?.categories ?? []), ...(category ? [category] : [])])]
    .sort((left, right) => categoryLabel(left).localeCompare(categoryLabel(right), locale))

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
                {MOVEMENT_TYPES.map((tender) => <option key={tender} value={tender}>{TYPE_LABELS[tender]}</option>)}
              </select>
              <select aria-label={doc('origin')} value={origin ?? ''}
                onChange={(event) => list.setFilter('origin', (event.target.value || undefined) as MovementOrigin | undefined)}>
                <option value="">{t('allOrigins')}</option>
                {MOVEMENT_ORIGINS.map((origin) => <option key={origin} value={origin}>{ORIGIN_LABELS[origin]}</option>)}
              </select>
              <select aria-label={t('method')} value={method ?? ''}
                onChange={(event) => list.setFilter('method', (event.target.value || undefined) as PaymentMethod | undefined)}>
                <option value="">{t('allMethods')}</option>
                {METHOD_FILTERS.map((month) => <option key={month} value={month}>{METHOD_LABELS[month]}</option>)}
              </select>
              <select aria-label={t('category')} value={category ?? ''}
                onChange={(event) => list.setFilter('category', (event.target.value || undefined) as MovementCategory | undefined)}>
                <option value="">{t('allCategories')}</option>
                {categories.map((category) => <option key={category} value={category}>{categoryLabel(category)}</option>)}
              </select>
            </>
          )}
          filterError={rangeError}
          note={featureFlags.mockMovements && <Badge tone="info">{MOCK_BADGE}</Badge>}
          columns={COLUMNS}
          rowKey={(movement) => movement.id}
          actions={(movement) => (
            <ListRowActions>
              <Button variant="secondary" onClick={() => setDetailId(movement.id)}>{common('viewDetail')}</Button>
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
      <Toast {...toast} />
    </>
  )
}
