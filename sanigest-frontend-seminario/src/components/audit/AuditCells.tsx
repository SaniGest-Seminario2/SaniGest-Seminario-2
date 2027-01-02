import { Link } from 'react-router'
import { fieldLabel, isHidden, isOneSided, type AuditNames } from '@/services/audit/changeTexts'
import { recordName, recordPath } from '@/services/audit/auditedRecord'
import { translator } from '@/shared/i18n'
import { recordTypeLabel, type AuditLogEntry } from '@/types/audit'
import { AuditValue } from './AuditValue'
import styles from './Audit.module.css'

const t = translator('audit')
const common = translator('common')

/** The changes that fit in a row; the rest is in the detail. */
const SHOWN_CHANGES = 3

export function PersonCell({ userId, name }: { userId: string | null; name: string | null }) {
  if (userId === null) return <span className={styles.muted}>{t('system')}</span>
  return name ?? <span className={styles.muted} title={userId}>{t('unknownPerson')}</span>
}

/** What it is and its number or name, with a link if it has a page. */
export function RecordCell({ entry, names }: { entry: AuditLogEntry; names: AuditNames }) {
  const name = recordName(entry, names)
  const path = recordPath(entry)
  return (
    <span className={styles.record}>
      <small>{recordTypeLabel(entry.documentType ?? '')}</small>
      {path ? <Link to={path}>{name ?? common('viewRecord')}</Link> : name}
      {entry.targetUserId !== null && <PersonCell userId={entry.targetUserId} name={entry.targetName} />}
    </span>
  )
}

/** The first changes, before and after; of something that was created or deleted whole, only how much it has. */
export function ChangeSummary({ companyId, entry, names }: { companyId: number; entry: AuditLogEntry; names: AuditNames }) {
  const { changes, documentType } = entry
  const total = changes.length + entry.omittedChanges
  if (total === 0) return entry.reason ?? '—'
  const oneSided = isOneSided(entry)
  if (oneSided && total > SHOWN_CHANGES) return t('dataCount', { count: total })
  const shown = changes.slice(0, SHOWN_CHANGES)
  return (
    <ul className={styles.summary}>
      {shown.map((change) => (
        <li key={change.field}>
          <span className={styles.muted}>{fieldLabel(change)}</span>
          {!isHidden(change) && (
            <>
              {': '}
              {!oneSided && <><AuditValue companyId={companyId} documentType={documentType} field={change.field} value={change.before} names={names} />{' → '}</>}
              <strong><AuditValue companyId={companyId} documentType={documentType} field={change.field}
                value={oneSided ? change.after ?? change.before : change.after} names={names} /></strong>
            </>
          )}
        </li>
      ))}
      {total > shown.length && <li className={styles.muted}>{t('more', { count: total - shown.length })}</li>}
    </ul>
  )
}
