import { useState } from 'react'
import { useParams } from 'react-router'
import { skipToken } from '@reduxjs/toolkit/query'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, LinkButton, PageHeader, Panel, Spinner } from '@/components/ui'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import { useGetSessionQuery } from '@/apis/cash/cashApi'
import { CashDocuments } from '@/components/cash/CashDocuments'
import { CashGuard } from '@/components/cash/CashGuard'
import { differenceTone } from '@/services/cash/cashMath'
import { useCashAccess } from '@/hooks/access/cashAccess'
import { sessionBadge } from '@/services/cash/sessionTime'
import { COUNT_LABEL, formatTime, GO_TO_CASH, NO_COLLECTIONS, SESSION_NOT_FOUND, sessionClosed } from '@/constants/cash'
import { TENDER_METHOD_LABELS, type CashSessionDetail } from '@/types/cash'
import { SessionDialog } from '@/components/cash/SessionDialog'
import styles from '@/components/cash/Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')

export function CashSessionDetailRoute() {
  return <CashGuard need="see"><CashSessionDetailPage /></CashGuard>
}

/**
 * `/cash/sessions/:sessionId`: the shift's record with its collections. Someone else's shift without
 * `CASH_SESSIONS_READ` answers 404, same as a nonexistent one: both are "Turno no encontrado". The owner of the open
 * shift collects and closes in `/cash`. On someone else's only the count is offered, to OWNER and ADMIN, if it
 * expired or has no expiry.
 */
function CashSessionDetailPage() {
  const companyId = useActiveCompanyId() as number
  const { sessionId = '' } = useParams()
  const { canOperate, canCloseOthers } = useCashAccess()
  const [counting, setCounting] = useState(false)
  const [toast, showToast] = useToast()
  const { data, error, refetch } = useGetSessionQuery({ companyId, sessionId })
  const { data: current } = useGetCurrentSessionQuery(canOperate ? { companyId } : skipToken)
  const back = <LinkButton to="/cash/sessions" variant="secondary">{t('backToSessions')}</LinkButton>

  if (error && isApiError(error) && error.status === 404) {
    return (
      <>
        <PageHeader title={SESSION_NOT_FOUND} actions={back} />
        <p>{t('sessionNotFoundText')}</p>
      </>
    )
  }
  if (error) {
    return (
      <>
        <PageHeader title={t('session')} actions={back} />
        <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
      </>
    )
  }
  if (!data) return <Spinner />
  const own = canOperate && current?.id === data.id && data.status === 'OPEN'
  // `current` not read yet: it is not known whether it is one's own.
  const countable = canCloseOthers && current !== undefined && !own && data.status === 'OPEN' && (data.expired || data.expiresAt === null)
  return (
    <>
      <PageHeader title={t('sessionNumber', { number: data.number })} description={t('openedBy', { name: data.openedBy })}
        actions={<>{own && <LinkButton to="/cash">{GO_TO_CASH}</LinkButton>}{countable && <Button onClick={() => setCounting(true)}>{COUNT_LABEL}</Button>}{back}</>} />
      <SessionDialog mode={counting && countable ? data : null} onClose={() => setCounting(false)} onOpened={() => undefined}
        onAlreadyOpen={() => undefined} onClosed={(session) => { setCounting(false); showToast(sessionClosed(session.number)) }} />
      <SessionSummary session={data} />
      <Panel as="article" className={styles.panel} aria-labelledby="cash-detail-collections">
        <h2 id="cash-detail-collections">{t('shiftPayments')}</h2>
        {data.collections.length === 0 ? <p className={styles.muted}>{NO_COLLECTIONS}</p> : (
          <ul className={styles.history} aria-label={t('shiftPayments')}>
            {data.collections.map((collection) => (
              <li key={collection.id}>
                <strong>{collection.number}</strong>
                <span>{formatTime(collection.createdAt)}</span>
                <span>{collection.invoiceNumber}</span>
                <span>{collection.customerName}</span>
                <strong>{formatMoney(collection.applied)}</strong>
                <span className={styles.muted}>{collection.tenders.map((tender) => TENDER_METHOD_LABELS[tender.method]).join(', ')}</span>
              </li>
            ))}
          </ul>
        )}
        <CashDocuments session={data} />
      </Panel>
      <Toast {...toast} />
    </>
  )
}

function SessionSummary({ session }: { session: CashSessionDetail }) {
  const badge = sessionBadge(session)
  const items: [string, React.ReactNode][] = [
    [t('status'), <Badge tone={badge.tone}>{badge.label}</Badge>],
    [t('openedAt'), formatDateTime(session.openedAt)],
    ...(session.expiresAt ? [[t('expiresAt'), formatDateTime(session.expiresAt)] as [string, React.ReactNode]] : []),
    [t('float'), formatMoney(session.openingFloat)],
    [t('collected'), formatMoney(session.totals.collected)],
    [t('cashPayments'), formatMoney(session.totals.netCash)],
    [t('cashSales'), formatMoney(session.totals.cashSales)],
    [t('cashRefunds'), formatMoney(session.totals.cashRefunds)],
    [t('otherMethods'), formatMoney(session.totals.otherMethods)],
    [t('expected'), formatMoney(session.totals.expectedCash)],
  ]
  if (session.status === 'CLOSED') {
    items.push([t('closedAt'), formatDateTime(session.closedAt)], [t('closedBy'), session.closedBy ?? '—'], [t('counted'), formatMoney(session.countedCash ?? '0.00')])
    if (session.difference !== null) items.push([t('difference'), <span className={styles[differenceTone(session.difference)]}>{formatMoney(session.difference)}</span>])
    if (session.notes) items.push([t('notes'), session.notes])
  }
  return (
    <Panel as="article" className={styles.panel} aria-label={t('sessionSummary')}>
      <dl className={styles.receipt}>
        {items.map(([key, values]) => <div key={key} style={{ display: 'contents' }}><dt>{key}</dt><dd>{values}</dd></div>)}
      </dl>
    </Panel>
  )
}
