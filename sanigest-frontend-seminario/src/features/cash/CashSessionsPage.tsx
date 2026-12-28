import { useState } from 'react'
import { Link } from 'react-router'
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
import { sessionBadge } from './model/sessionTime'
import { MOCK_BADGE, SESSIONS_TITLE } from './model/texts'
import { SESSION_STATUS_LABELS, SESSION_STATUSES, type CashSession, type SessionStatus } from './model/types'
import styles from './Cash.module.css'

export const SESSIONS_DESCRIPTION = 'Turnos de caja con su fondo, el efectivo esperado, el contado y la diferencia.'
export const OWN_ONLY = 'Solo tus turnos'
const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
const STATUS_OPTIONS = [{ value: '', label: 'Todos' }, ...SESSION_STATUSES.map((value) => ({ value, label: SESSION_STATUS_LABELS[value] }))]
const DATES = ['from', 'to'] as const
export const CASHIER_FILTER = 'Cajero'
/** El servidor admite hasta 100 por página. */
const CASHIERS_SIZE = 100

export function CashSessionsRoute() {
  return <CashGuard need="see"><CashSessionsPage /></CashGuard>
}

const money = (v: string | null) => (v === null ? '—' : formatMoney(v))

/**
 * `/cash/sessions`: historial de turnos, del más reciente al más antiguo (el servidor no admite otro orden). Sin
 * `CASH_SESSIONS_READ` el servidor solo devuelve los propios e ignora `cashierId`, así que el filtro "Cajero" no se
 * muestra.
 */
function CashSessionsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canOperate, canReadAll } = useCashAccess()
  const list = useListQueryParams<SessionStatus, Record<never, string>, (typeof DATES)[number]>({ statuses: SESSION_STATUSES, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const [cashierId, setCashierId] = useState('')
  const { data, error, isFetching, refetch } = useGetSessionsQuery(rangeError ? skipToken : {
    companyId, status: list.status, from, to, cashierId: canReadAll && cashierId ? cashierId : undefined, page: list.page, size: 20,
  })
  // No hay listado de cajeros que ACCOUNTANT pueda leer: las opciones salen de los turnos más recientes.
  const { data: recent } = useGetSessionsQuery(canReadAll ? { companyId, size: CASHIERS_SIZE } : skipToken)
  const cashiers = new Map((recent?.items ?? []).map((s) => [s.cashierId, s.openedBy]))
  for (const s of data?.items ?? []) cashiers.set(s.cashierId, s.openedBy)
  const statusFilter = {
    label: 'Estado', value: list.status ?? '', options: STATUS_OPTIONS,
    onChange: (value: string) => list.setStatus(value === '' ? undefined : (value as SessionStatus)),
  }
  const cashierFilter = {
    label: CASHIER_FILTER, value: cashierId,
    options: [{ value: '', label: 'Todos' }, ...[...cashiers].sort((a, b) => a[1].localeCompare(b[1])).map(([value, label]) => ({ value, label }))],
    onChange: (value: string) => { setCashierId(value); list.setPage(0) },
  }

  const columns: readonly Column<CashSession>[] = [
    { key: 'number', header: 'Turno', render: (s) => <Link to={`/cash/sessions/${s.id}`}>{s.number}</Link> },
    { key: 'cashier', header: 'Cajero', render: (s) => s.openedBy },
    { key: 'openedAt', header: 'Apertura', render: (s) => formatDateTime(s.openedAt) },
    { key: 'closedAt', header: 'Cierre', render: (s) => formatDateTime(s.closedAt) },
    { key: 'float', header: 'Fondo', align: 'end', render: (s) => formatMoney(s.openingFloat) },
    { key: 'expected', header: 'Esperado', align: 'end', render: (s) => formatMoney(s.totals.expectedCash) },
    { key: 'counted', header: 'Contado', render: (s) => money(s.countedCash) },
    {
      key: 'difference', header: 'Diferencia',
      render: (s) => (s.difference === null ? '—' : <span className={styles[differenceTone(s.difference)]}>{formatMoney(s.difference)}</span>),
    },
    { key: 'status', header: 'Estado', render: (s) => { const { tone, label } = sessionBadge(s); return <Badge tone={tone}>{label}</Badge> } },
  ]

  return (
    <>
      <PageHeader title={SESSIONS_TITLE} description={SESSIONS_DESCRIPTION}
        actions={canOperate ? <LinkButton to="/cash">Volver a caja</LinkButton> : undefined} />
      <ListPanel
        caption="Turnos de caja"
        filter={canReadAll ? [statusFilter, cashierFilter] : statusFilter}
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
        filtered={list.hasFilters || (canReadAll && cashierId !== '')}
        showTotal
      />
    </>
  )
}
