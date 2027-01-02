import { Button, DataTable, DetailList, Modal, type Column } from '@/components/ui'
import { fieldLabel, isHidden, type AuditNames } from '@/services/audit/changeTexts'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { actionLabel, type AuditChange, type AuditLogEntry } from '@/types/audit'
import { PersonCell, RecordCell } from './AuditCells'
import { AuditValue } from './AuditValue'
import styles from './Audit.module.css'

const t = translator('audit')
const common = translator('common')

type AuditEntryModalProps = { companyId: number; entry: AuditLogEntry | null; names: AuditNames; onClose: () => void }

/** Everything the log knows about an action: who, when, why, and each value before and after. */
export function AuditEntryModal({ companyId, entry, names, onClose }: AuditEntryModalProps) {
  return (
    <Modal open={entry !== null} title={entry ? actionLabel(entry.action) : ''} wide onClose={onClose}
      footer={<Button variant="secondary" onClick={onClose}>{common('close')}</Button>}>
      {entry && <EntryDetail companyId={companyId} entry={entry} names={names} />}
    </Modal>
  )
}

function EntryDetail({ companyId, entry, names }: { companyId: number; entry: AuditLogEntry; names: AuditNames }) {
  const renderValue = (change: AuditChange, value: string | null) => (isHidden(change)
    ? <span className={styles.muted}>{t('hiddenValue')}</span>
    : <AuditValue companyId={companyId} documentType={entry.documentType} field={change.field} value={value} names={names} />)
  const columns: readonly Column<AuditChange>[] = [
    { key: 'field', header: t('field'), render: (change) => fieldLabel(change) },
    { key: 'before', header: t('before'), render: (change) => renderValue(change, change.before) },
    { key: 'after', header: t('after'), render: (change) => renderValue(change, change.after) },
  ]
  return (
    <div className={styles.detail}>
      <DetailList items={[
        { label: t('who'), value: <PersonCell userId={entry.actorUserId} name={entry.actorName} /> },
        { label: t('when'), value: formatDateTime(entry.occurredAt) },
        { label: t('record'), value: <RecordCell entry={entry} names={names} /> },
        ...(entry.reason ? [{ label: t('reason'), value: entry.reason }] : []),
      ]} />
      <DataTable caption={t('changes')} columns={columns} rows={entry.changes} rowKey={(change) => change.field} emptyState={<p>{t('noChanges')}</p>} />
      {entry.omittedChanges > 0 && <p className={styles.muted}>{t('omitted', { count: entry.omittedChanges })}</p>}
    </div>
  )
}
