import { useState } from 'react'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useGetAuditLogQuery } from '@/apis/audit/auditApi'
import { Button, DataTable, Pagination, type Column } from '@/components/ui'
import { useAuditNames } from '@/hooks/audit/useAuditNames'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { actionLabel, type AuditedDocument, type AuditLogEntry } from '@/types/audit'
import { ChangeSummary, PersonCell } from './AuditCells'
import { AuditEntryModal } from './AuditEntryModal'
import styles from './Audit.module.css'

const t = translator('audit')
const common = translator('common')


export type RecordHistoryProps = { companyId: number; documentType: AuditedDocument; documentId: string }

/** Everything that was done to one record, newest first. Only for whoever has `AUDIT_READ`. */
export function RecordHistory({ companyId, documentType, documentId }: RecordHistoryProps) {
  const [page, setPage] = useState(0)
  const [opened, setOpened] = useState<AuditLogEntry | null>(null)
  // Saving the record on another screen adds an entry: it is always read again on entering.
  const { data, error, isFetching, refetch } = useGetAuditLogQuery(
    { companyId, documentType, documentId, page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const names = useAuditNames(companyId, data?.items ?? [])
  const columns: readonly Column<AuditLogEntry>[] = [
    { key: 'when', header: t('when'), render: (entry) => formatDateTime(entry.occurredAt) },
    { key: 'who', header: t('who'), render: (entry) => <PersonCell userId={entry.actorUserId} name={entry.actorName} /> },
    { key: 'action', header: t('action'), render: (entry) => actionLabel(entry.action) },
    { key: 'changes', header: t('changes'), render: (entry) => <ChangeSummary companyId={companyId} entry={entry} names={names} /> },
  ]
  return (
    <div className={styles.history}>
      <p className={styles.muted}>{t('historyText')}</p>
      <DataTable caption={t('history')} columns={columns} rows={data?.items} rowKey={(entry) => entry.id} loading={isFetching} error={error}
        onRetry={() => void refetch()} emptyState={<p>{t('noHistory')}</p>}
        actions={(entry) => <Button variant="secondary" onClick={() => setOpened(entry)}>{common('viewDetail')}</Button>}
        footer={data && data.totalPages > 1 && <Pagination page={data} disabled={isFetching} onPageChange={setPage} />} />
      <AuditEntryModal companyId={companyId} entry={opened} names={names} onClose={() => setOpened(null)} />
    </div>
  )
}
