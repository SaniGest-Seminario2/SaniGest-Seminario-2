import { useParams } from 'react-router'
import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage, isApiError } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, LinkButton, PageHeader, Panel, Spinner } from '@/shared/ui'
import { useGetCurrentSessionQuery, useGetSessionQuery } from './api/cashApi'
import { CashGuard } from './CashGuard'
import { differenceTone } from './model/cashMath'
import { useCashAccess } from './model/cashAccess'
import { formatTime, NO_COLLECTIONS, SESSION_NOT_FOUND } from './model/texts'
import { SESSION_STATUS_LABELS, TENDER_METHOD_LABELS, type CashSessionDetail } from './model/types'
import styles from './Cash.module.css'

export const GO_TO_CASH = 'Ir a caja'

export function CashSessionDetailRoute() {
  return <CashGuard need="see"><CashSessionDetailPage /></CashGuard>
}

/**
 * `/cash/sessions/:sessionId`: ficha del turno con sus cobros. Un turno ajeno sin `CASH_SESSIONS_READ` responde 404,
 * igual que uno inexistente: los dos son "Turno no encontrado". Solo el dueño del turno abierto cobra y cierra, y lo
 * hace en `/cash`; en un turno ajeno no se ofrece ninguna acción.
 */
function CashSessionDetailPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { sessionId = '' } = useParams()
  const { canOperate } = useCashAccess()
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
  return (
    <>
      <PageHeader title={`Turno ${data.number}`} description={`Cajero: ${data.openedBy}`}
        actions={<>{own && <LinkButton to="/cash">{GO_TO_CASH}</LinkButton>}{back}</>} />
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
      </Panel>
    </>
  )
}

function SessionSummary({ session: s }: { session: CashSessionDetail }) {
  const items: [string, React.ReactNode][] = [
    ['Estado', <Badge tone={s.status === 'OPEN' ? 'success' : 'neutral'}>{SESSION_STATUS_LABELS[s.status]}</Badge>],
    ['Apertura', formatDateTime(s.openedAt)],
    ['Fondo', formatMoney(s.openingFloat)],
    ['Cobrado', formatMoney(s.totals.collected)],
    ['Efectivo neto', formatMoney(s.totals.netCash)],
    ['Otros medios', formatMoney(s.totals.otherMethods)],
    ['Esperado', formatMoney(s.totals.expectedCash)],
  ]
  if (s.status === 'CLOSED') {
    items.push(['Cierre', formatDateTime(s.closedAt)], ['Contado', formatMoney(s.countedCash ?? '0.00')])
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
