import { useState } from 'react'
import { Link } from 'react-router'
import { skipToken } from '@reduxjs/toolkit/query'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetSessionsQuery } from '@/apis/cash/cashApi'
import { CashGuard } from '@/components/cash/CashGuard'
import { differenceTone } from '@/services/cash/cashMath'
import { useCashAccess } from '@/hooks/access/cashAccess'
import { sessionBadge } from '@/services/cash/sessionTime'
import { CASHIER_FILTER, MOCK_BADGE, OWN_ONLY, SESSIONS_DESCRIPTION, SESSIONS_TITLE } from '@/constants/cash'
import { SESSION_STATUS_LABELS, SESSION_STATUSES, type SessionStatus } from '@/types/cash'
import type { CashSession } from '@/types/cashSession'
import styles from '@/components/cash/Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')

const RANGE_ERROR = common('rangeError')
const STATUS_OPTIONS = [{ value: '', label: common('all') }, ...SESSION_STATUSES.map((value) => ({ value, label: SESSION_STATUS_LABELS[value] }))]
const DATES = ['from', 'to'] as const
/** The server accepts up to 100 per page. */
const CASHIERS_SIZE = 100

export function CashSessionsRoute() {
  return <CashGuard need="see"><CashSessionsPage /></CashGuard>
}

const money = (v: string | null) => (v === null ? '—' : formatMoney(v))

/**
 * `/cash/sessions`: shift history, from most recent to oldest (the server accepts no other order). Without
 * `CASH_SESSIONS_READ` the server only returns one's own and ignores `cashierId`, so the "Cajero" filter is not
 * shown.
 */
function CashSessionsPage() {
  const companyId = useActiveCompanyId() as number
  const { canOperate, canReadAll } = useCashAccess()
  const list = useListQueryParams<SessionStatus, Record<never, string>, (typeof DATES)[number]>({ statuses: SESSION_STATUSES, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const [cashierId, setCashierId] = useState('')
  const { data, error, isFetching, refetch } = useGetSessionsQuery(rangeError ? skipToken : {
    companyId, status: list.status, from, to, cashierId: canReadAll && cashierId ? cashierId : undefined, page: list.page, size: 20,
  })
  // There is no list of cashiers that ACCOUNTANT can read: the options come from the most recent shifts.
  const { data: recent } = useGetSessionsQuery(canReadAll ? { companyId, size: CASHIERS_SIZE } : skipToken)
  const cashiers = new Map((recent?.items ?? []).map((s) => [s.cashierId, s.openedBy]))
  for (const s of data?.items ?? []) cashiers.set(s.cashierId, s.openedBy)
  const statusFilter = {
    label: t('status'), value: list.status ?? '', options: STATUS_OPTIONS,
    onChange: (value: string) => list.setStatus(value === '' ? undefined : (value as SessionStatus)),
  }
  const cashierFilter = {
    label: CASHIER_FILTER, value: cashierId,
    options: [{ value: '', label: common('all') }, ...[...cashiers].sort((a, b) => a[1].localeCompare(b[1])).map(([value, label]) => ({ value, label }))],
    onChange: (value: string) => { setCashierId(value); list.setPage(0) },
  }

  const columns: readonly Column<CashSession>[] = [
    { key: 'number', header: t('shift'), render: (s) => <Link to={`/cash/sessions/${s.id}`}>{s.number}</Link> },
    { key: 'cashier', header: t('cashier'), render: (s) => s.openedBy },
    { key: 'openedAt', header: t('openedAt'), render: (s) => formatDateTime(s.openedAt) },
    { key: 'closedAt', header: t('closedAt'), render: (s) => formatDateTime(s.closedAt) },
    { key: 'float', header: t('float'), align: 'end', render: (s) => formatMoney(s.openingFloat) },
    { key: 'expected', header: t('expected'), align: 'end', render: (s) => formatMoney(s.totals.expectedCash) },
    { key: 'counted', header: t('counted'), render: (s) => money(s.countedCash) },
    {
      key: 'difference', header: t('difference'),
      render: (s) => (s.difference === null ? '—' : <span className={styles[differenceTone(s.difference)]}>{formatMoney(s.difference)}</span>),
    },
    { key: 'status', header: t('status'), render: (s) => { const { tone, label } = sessionBadge(s); return <Badge tone={tone}>{label}</Badge> } },
  ]

  return (
    <>
      <PageHeader title={SESSIONS_TITLE} description={SESSIONS_DESCRIPTION}
        actions={canOperate ? <LinkButton to="/cash">{t('backToCash')}</LinkButton> : undefined} />
      <ListPanel
        caption={t('sessions')}
        filter={canReadAll ? [statusFilter, cashierFilter] : statusFilter}
        extraFilters={(
          <>
            <label>{common('from')} <input type="date" value={from ?? ''} max={to} onChange={(e) => list.setDate('from', e.target.value || undefined)} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from} onChange={(e) => list.setDate('to', e.target.value || undefined)} /></label>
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
        emptyText={t('noSessions')}
        noResultsText={t('noSessionResults')}
        filtered={list.hasFilters || (canReadAll && cashierId !== '')}
        showTotal
      />
    </>
  )
}
