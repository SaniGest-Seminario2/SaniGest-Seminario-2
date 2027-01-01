import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { Alert, Button, Modal } from '@/components/ui'
import { useExtendSessionMutation } from '@/apis/cash/cashApi'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import type { CashSession } from '@/types/cashSession'
import { DurationField } from './DurationField'
import { extensionLimit, hoursRange, parseHours, relativeTime } from '@/services/cash/sessionTime'
import { EXTEND_LABEL, EXTEND_UNCERTAIN, SESSION_CHANGED } from '@/constants/cash'
import { useNow } from '@/hooks/cash/useNow'
import styles from './Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')

/** A shift with an expiry. */
export type ExpiringSession = CashSession & { expiresAt: string }
type Props = {
  /** `null` = closed. */
  session: ExpiringSession | null
  onClose: () => void
  onExtended: (session: CashSession) => void
}

/** Adds hours to the shift before it expires. */
export function ExtendDialog({ session, onClose, onExtended }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={session !== null} title={EXTEND_LABEL} onClose={onClose} busy={busy}>
      {session && <ExtendForm session={session} onClose={onClose} onExtended={onExtended} onBusy={setBusy} />}
    </Modal>
  )
}

type FormProps = Omit<Props, 'session'> & { session: ExpiringSession; onBusy: (busy: boolean) => void }

function ExtendForm({ session, onClose, onExtended, onBusy }: FormProps) {
  const companyId = useActiveCompanyId() as number
  const [extendSession] = useExtendSessionMutation()
  const { refetch } = useGetCurrentSessionQuery({ companyId })
  const now = useNow()
  const [value, setValue] = useState('1')
  const [notice, setNotice] = useState<string | null>(null)
  const max = extensionLimit(session.expiresAt, now)
  const hours = parseHours(value, max)

  const [submit, saving] = useSingleSubmit(async (body: { hours: number; version: number }) => {
    onBusy(true)
    try {
      const result = await extendSession({ companyId, sessionId: session.id, body })
      if (result.data) onExtended(result.data)
      else if (isUncertainWrite(result.error)) setNotice(EXTEND_UNCERTAIN)
      else if (isApiError(result.error) && result.error.status === 409) {
        // If it already expired or was closed, reading it again closes this dialog and the page explains it.
        setNotice(SESSION_CHANGED)
        await refetch()
      } else setNotice(getErrorMessage(result.error))
    } finally {
      onBusy(false)
    }
  })

  return (
    <form noValidate onSubmit={(event) => {
      event.preventDefault()
      if (hours !== null) void submit({ hours, version: session.version })
    }}>
      <p>{t('expires', { when: relativeTime(session.expiresAt, now) })}</p>
      {notice && <Alert variant="info"><p>{notice}</p></Alert>}
      {max < 1 ? <p>{t('extendLimit')}</p> : (
        <DurationField label={t('extraHours')} value={value} max={max} from={Date.parse(session.expiresAt)} now={now}
          error={hours === null ? hoursRange(max) : undefined} onChange={setValue} />
      )}
      <div className={styles.actions}>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={t('extending')} disabled={hours === null}>{t('extendAction')}</Button>
      </div>
    </form>
  )
}
