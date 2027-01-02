import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useGetAuditLogQuery } from '@/apis/audit/auditApi'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import { useGetMembersQuery } from '@/apis/team/teamApi'
import { ListPanel } from '@/components/common/ListPanel'
import { Button, type Column } from '@/components/ui'
import { getErrorMessage } from '@/errors/apiError'
import { useAuditNames } from '@/hooks/audit/useAuditNames'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { useUuidParam } from '@/hooks/shared-ledger/useUuidParam'
import { auditRangeError } from '@/services/audit/auditRange'
import { memberDisplayName } from '@/services/team/memberDisplayName'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import {
  actionLabel, AUDIT_ACTIONS, AUDITED_RECORDS, recordTypeLabel, type AuditAction, type AuditedRecord, type AuditLogEntry,
} from '@/types/audit'
import { ChangeSummary, PersonCell, RecordCell } from './AuditCells'
import { AuditEntryModal } from './AuditEntryModal'
import styles from './Audit.module.css'

const t = translator('audit')
const common = translator('common')

/** The most the server gives at once; a company has far fewer. */
const MAX_PEOPLE = 100
const FILTERS = { type: AUDITED_RECORDS, action: AUDIT_ACTIONS } as const
const DATES = ['from', 'to'] as const

/** Who can be chosen in the filter: also those who left, because what they did is still in the log. */
function usePeople(companyId: number) {
  const canRead = usePermission('MEMBERS_READ')
  const query = { companyId, page: 0, size: MAX_PEOPLE }
  const { data: present } = useGetMembersQuery(canRead ? query : skipToken)
  const { data: former } = useGetMembersQuery(canRead ? { ...query, status: 'INACTIVE' } : skipToken)
  const { data: me } = useGetMeQuery()
  return [...(present?.items ?? []), ...(former?.items ?? [])]
    .map((member) => ({ value: member.userId, label: memberDisplayName(member, me?.id).name }))
}

/** Everything that was done in the company. The filters are in the URL: they survive reloading and can be shared. */
export function AuditTab() {
  const companyId = useActiveCompanyId() as number
  const list = useListQueryParams<never, { type: AuditedRecord; action: AuditAction }, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [actorUserId, setActorUserId] = useUuidParam('person')
  const [opened, setOpened] = useState<AuditLogEntry | null>(null)
  const people = usePeople(companyId)

  const { from, to } = list.dates
  const { type, action } = list.filters
  const rangeError = auditRangeError(from, to)
  const { data, error, isFetching, refetch } = useGetAuditLogQuery(
    rangeError ? skipToken : { companyId, page: list.page, size: TABLE_PAGE_SIZE, from, to, actorUserId, documentType: type, action },
    { refetchOnMountOrArgChange: true })
  const names = useAuditNames(companyId, data?.items ?? [])

  const columns: readonly Column<AuditLogEntry>[] = [
    { key: 'when', header: t('when'), render: (entry) => formatDateTime(entry.occurredAt) },
    { key: 'who', header: t('who'), render: (entry) => <PersonCell userId={entry.actorUserId} name={entry.actorName} /> },
    { key: 'action', header: t('action'), render: (entry) => actionLabel(entry.action) },
    { key: 'record', header: t('record'), render: (entry) => <RecordCell entry={entry} names={names} /> },
    { key: 'changes', header: t('changes'), render: (entry) => <ChangeSummary companyId={companyId} entry={entry} names={names} /> },
  ]
  return (
    <>
      <p className={styles.note}>{t('description')}</p>
      <ListPanel
        caption={t('title')}
        filter={[
          {
            label: t('who'), value: actorUserId ?? '', onChange: (value) => setActorUserId(value || undefined),
            options: [{ value: '', label: t('allPeople') }, ...people],
          },
          {
            label: t('record'), value: type ?? '', onChange: (value) => list.setFilter('type', (value || undefined) as AuditedRecord | undefined),
            options: [{ value: '', label: t('allRecords') }, ...AUDITED_RECORDS.map((value) => ({ value, label: recordTypeLabel(value) }))],
          },
          {
            label: t('action'), value: action ?? '', onChange: (value) => list.setFilter('action', (value || undefined) as AuditAction | undefined),
            options: [{ value: '', label: t('allActions') }, ...AUDIT_ACTIONS.map((value) => ({ value, label: actionLabel(value) }))],
          },
        ]}
        extraFilters={(
          <>
            <label>{common('from')} <input type="date" value={from ?? ''} max={to}
              onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from}
              onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        note={!from && !to && t('lastYear')}
        filterError={rangeError}
        columns={columns}
        rowKey={(entry) => entry.id}
        actions={(entry) => <Button variant="secondary" onClick={() => setOpened(entry)}>{common('viewDetail')}</Button>}
        data={rangeError ? undefined : data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('empty')}
        noResultsText={t('noResults')}
        filtered={list.hasFilters || actorUserId !== undefined}
        noun={t('noun')}
        showTotal
      />
      <AuditEntryModal companyId={companyId} entry={opened} names={names} onClose={() => setOpened(null)} />
    </>
  )
}
