import { useState } from 'react'
import { useParams } from 'react-router'
import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage, isApiError } from '@/shared/api'
import { useToast } from '@/shared/components/Toast'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, LinkButton, PageHeader, Panel, Spinner } from '@/shared/ui'
import { useGetCurrentSessionQuery, useGetSessionQuery } from './api/cashApi'
import { CashDocuments } from './CashDocuments'
import { CashGuard } from './CashGuard'
import { differenceTone } from './model/cashMath'
import { useCashAccess } from './model/cashAccess'
import { sessionBadge } from './model/sessionTime'
import { COUNT_LABEL, formatTime, NO_COLLECTIONS, SESSION_NOT_FOUND, sessionClosed } from './model/texts'
import { TENDER_METHOD_LABELS, type CashSessionDetail } from './model/types'
import { SessionDialog } from './SessionDialog'
import styles from './Cash.module.css'

export const GO_TO_CASH = 'Ir a caja'

export function CashSessionDetailRoute() {
  return <CashGuard need="see"><CashSessionDetailPage /></CashGuard>
}

/**
 * `/cash/sessions/:sessionId`: ficha del turno con sus cobros. Un turno ajeno sin `CASH_SESSIONS_READ` responde 404,
 * igual que uno inexistente: los dos son "Turno no encontrado". El dueño del turno abierto cobra y cierra en
 * `/cash`. En uno ajeno solo se ofrece el arqueo, a OWNER y ADMIN, si venció o no tiene vencimiento.
 */
function CashSessionDetailPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { sessionId = '' } = useParams()
  const { canOperate, canCloseOthers } = useCashAccess()
  const [counting, setCounting] = useState(false)
  const [toast, showToast] = useToast()
  const { data, error, refetch } = useGetSessionQuery({ companyId, sessionId })
  const { data: current } = useGetCurrentSessionQuery(canOperate ? { companyId } : skipToken)
  const back = <LinkButton to="/cash/sessions" variant="secondary">Volver al historial</LinkButton>

  if (error && isApiError(error) && error.status === 404) {
    return (
      <>
        <PageHeader title={SESSION_NOT_FOUND} actions={back} />
        <p>El turno no existe o no tienes acceso a él.</p>
      </>
    )
  }
  if (error) {
    return (
      <>
        <PageHeader title="Turno de caja" actions={back} />
        <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>Reintentar</Button></Alert>
      </>
    )
  }
  if (!data) return <Spinner />
  const own = canOperate && current?.id === data.id && data.status === 'OPEN'
  // `current` sin leer: aún no se sabe si es el propio.
  const countable = canCloseOthers && current !== undefined && !own && data.status === 'OPEN' && (data.expired || data.expiresAt === null)
  return (
    <>
      <PageHeader title={`Turno ${data.number}`} description={`Cajero: ${data.openedBy}`}
        actions={<>{own && <LinkButton to="/cash">{GO_TO_CASH}</LinkButton>}{countable && <Button onClick={() => setCounting(true)}>{COUNT_LABEL}</Button>}{back}</>} />
      <SessionDialog mode={counting && countable ? data : null} onClose={() => setCounting(false)} onOpened={() => undefined}
        onAlreadyOpen={() => undefined} onClosed={(s) => { setCounting(false); showToast(sessionClosed(s.number)) }} />
      <SessionSummary session={data} />
      <Panel as="article" className={styles.panel} aria-labelledby="cash-detail-collections">
        <h2 id="cash-detail-collections">Cobros del turno</h2>
        {data.collections.length === 0 ? <p className={styles.muted}>{NO_COLLECTIONS}</p> : (
          <ul className={styles.history} aria-label="Cobros del turno">
            {data.collections.map((c) => (
              <li key={c.id}>
                <strong>{c.number}</strong>
                <span>{formatTime(c.createdAt)}</span>
                <span>{c.invoiceNumber}</span>
                <span>{c.customerName}</span>
                <strong>{formatMoney(c.applied)}</strong>
                <span className={styles.muted}>{c.tenders.map((t) => TENDER_METHOD_LABELS[t.method]).join(', ')}</span>
              </li>
            ))}
          </ul>
        )}
        <CashDocuments session={data} />
      </Panel>
      {toast}
    </>
  )
}

function SessionSummary({ session: s }: { session: CashSessionDetail }) {
  const badge = sessionBadge(s)
  const items: [string, React.ReactNode][] = [
    ['Estado', <Badge tone={badge.tone}>{badge.label}</Badge>],
    ['Apertura', formatDateTime(s.openedAt)],
    ...(s.expiresAt ? [['Vencimiento', formatDateTime(s.expiresAt)] as [string, React.ReactNode]] : []),
    ['Fondo', formatMoney(s.openingFloat)],
    ['Cobrado', formatMoney(s.totals.collected)],
    ['Efectivo de cobros', formatMoney(s.totals.netCash)],
    ['Ventas en efectivo', formatMoney(s.totals.cashSales)],
    ['Devoluciones en efectivo', formatMoney(s.totals.cashRefunds)],
    ['Otros medios', formatMoney(s.totals.otherMethods)],
    ['Esperado', formatMoney(s.totals.expectedCash)],
  ]
  if (s.status === 'CLOSED') {
    items.push(['Cierre', formatDateTime(s.closedAt)], ['Cerrado por', s.closedBy ?? '—'], ['Contado', formatMoney(s.countedCash ?? '0.00')])
    if (s.difference !== null) items.push(['Diferencia', <span className={styles[differenceTone(s.difference)]}>{formatMoney(s.difference)}</span>])
    if (s.notes) items.push(['Notas', s.notes])
  }
  return (
    <Panel as="article" className={styles.panel} aria-label="Resumen del turno">
      <dl className={styles.receipt}>
        {items.map(([k, v]) => <div key={k} style={{ display: 'contents' }}><dt>{k}</dt><dd>{v}</dd></div>)}
      </dl>
    </Panel>
  )
}
