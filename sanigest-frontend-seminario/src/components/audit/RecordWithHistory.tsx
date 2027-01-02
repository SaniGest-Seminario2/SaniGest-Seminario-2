import type { ReactNode } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { Tabs } from '@/components/ui'
import { usePermission } from '@/hooks/company/usePermission'
import { translator } from '@/shared/i18n'
import { RecordHistory, type RecordHistoryProps } from './RecordHistory'
import styles from './Audit.module.css'

const t = translator('audit')

/** Same value as in the records that already had tabs. */
const HISTORY_TAB = 'audit'

/** A record without tabs of its own: its content and, for whoever can read the log, its history in `?tab=audit`. */
export function RecordWithHistory({ children, ...history }: RecordHistoryProps & { children: ReactNode }) {
  const canReadAudit = usePermission('AUDIT_READ')
  const { pathname, state } = useLocation()
  const [params] = useSearchParams()
  if (!canReadAudit) return children
  const showsHistory = params.get('tab') === HISTORY_TAB
  return (
    <div className={styles.tabs}>
      <Tabs label={t('recordTabs')} variant="pills" items={[
        { to: pathname, label: t('detail'), active: !showsHistory, replace: true, state },
        { to: `?tab=${HISTORY_TAB}`, label: t('history'), active: showsHistory, replace: true, state },
      ]}>
        {showsHistory && <div className={styles.screenOnly}><RecordHistory {...history} /></div>}
        {/* The record is what gets printed, whichever tab is open. */}
        <div className={showsHistory ? styles.printOnly : undefined}>{children}</div>
      </Tabs>
    </div>
  )
}
