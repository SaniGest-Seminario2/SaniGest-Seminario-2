import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetSessionsQuery } from './api/cashApi'
import { CashGuard } from './CashGuard'
import { differenceTone } from './model/cashMath'
import { useCashAccess } from './model/cashAccess'
import { MOCK_BADGE, SESSIONS_TITLE } from './model/texts'
import { SESSION_STATUS_LABELS, SESSION_STATUSES, type CashSession, type SessionStatus } from './model/types'
import styles from './Cash.module.css'

export const SESSIONS_DESCRIPTION = 'Turnos de caja con su fondo, el efectivo esperado, el contado y la diferencia.'
export const OWN_ONLY = 'Solo tus turnos'
const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
const STATUS_OPTIONS = [{ value: '', label: 'Todos' }, ...SESSION_STATUSES.map((value) => ({ value, label: SESSION_STATUS_LABELS[value] }))]
const DATES = ['from', 'to'] as const

export function CashSessionsRoute() {
  return <CashGuard need="see"><CashSessionsPage /></CashGuard>
}

const money = (v: string | null) => (v === null ? '—' : formatMoney(v))

/** `/cash/sessions`: historial de turnos. Sin el permiso de ver todos, el servidor solo devuelve los propios. */
function CashSessionsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canOperate, canReadAll } = useCashAccess()
  const list = useListQueryParams<SessionStatus, Record<never, string>, (typeof DATES)[number]>({ statuses: SESSION_STATUSES, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetSessionsQuery(rangeError ? skipToken : {
    companyId, status: list.status, from, to, page: list.page, size: 20,
  })

  const columns: readonly Column<CashSession>[] = [
    { key: 'number', header: 'Turno', render: (s) => s.number },
    { key: 'cashier', header: 'Cajero', render: (s) => s.openedBy },
    { key: 'openedAt', header: 'Apertura', render: (s) => formatDateTime(s.openedAt) },
    { key: 'closedAt', header: 'Cierre', render: (s) => formatDateTime(s.closedAt) },
    { key: 'float', header: 'Fondo', render: (s) => formatMoney(s.openingFloat) },
    { key: 'expected', header: 'Esperado', render: (s) => formatMoney(s.totals.expectedCash) },
    { key: 'counted', header: 'Contado', render: (s) => money(s.countedCash) },
    {
      key: 'difference', header: 'Diferencia',
      render: (s) => (s.difference === null ? '—' : <span className={styles[differenceTone(s.difference)]}>{formatMoney(s.difference)}</span>),
    },
    { key: 'status', header: 'Estado', render: (s) => <Badge tone={s.status === 'OPEN' ? 'success' : 'neutral'}>{SESSION_STATUS_LABELS[s.status]}</Badge> },
  ]

  return (
    <>
      <PageHeader title={SESSIONS_TITLE} description={SESSIONS_DESCRIPTION}
        actions={canOperate ? <LinkButton to="/cash">Volver a caja</LinkButton> : undefined} />
      <ListPanel
        caption="Turnos de caja"
        filter={{
          label: 'Estado', value: list.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as SessionStatus)),
        }}
        extraFilters={(
          <>
            <label>Desde <input type="date" value={from ?? ''} max={to} onChange={(e) => list.setDate('from', e.target.value || undefined)} /></label>
            <label>Hasta <input type="date" value={to ?? ''} min={from} onChange={(e) => list.setDate('to', e.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        note={<>{!canReadAll && OWN_ONLY}{featureFlags.mockCash && <Badge tone="info">{MOCK_BADGE}</Badge>}</>}
        columns={columns}
        rowKey={(s) => s.id}
        data={rangeError ? undefined : data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText="Aún no hay turnos de caja"
        noResultsText="No hay turnos para mostrar"
        filtered={list.hasFilters}
        showTotal
      />
    </>
  )
}
