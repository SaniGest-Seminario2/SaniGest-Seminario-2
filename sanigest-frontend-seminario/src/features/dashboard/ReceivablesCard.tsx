import { Link } from 'react-router'
import { useGetReceivablesQuery } from '@/features/receivables/api/receivablesApi'
import { addDays, formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Badge } from '@/shared/ui'
import { Card, CardError } from './Card'
import styles from './Dashboard.module.css'

const ROWS = 5
const DUE_SOON_DAYS = 7
const days = (n: number) => `${n} ${n === 1 ? 'día' : 'días'}`

/** Lo que deben los clientes: vencido, por vencer esta semana y las facturas que vencen (o vencieron) primero. */
export function ReceivablesCard({ companyId }: { companyId: number }) {
  const today = todayIso()
  const options = { skip: !companyId, refetchOnMountOrArgChange: true }
  const all = useGetReceivablesQuery({ companyId, size: ROWS, sort: 'dueDate' }, options)
  const soon = useGetReceivablesQuery({ companyId, size: 1, from: today, to: addDays(today, DUE_SOON_DAYS - 1) }, options)
  const data = all.currentData
  const dueSoon = soon.currentData
  const failed = (all.error && !data) || (soon.error && !dueSoon)
  const ready = data && dueSoon && !failed
  return (
    <Card title="Cuentas por cobrar" subtitle={ready ? `${formatMoney(data.summary.outstanding)} pendientes en total` : undefined}
      actions={ready && data.totalElements > 0 && <Link to="/receivables">Ver todas</Link>}>
      {failed && <CardError onRetry={() => { void all.refetch(); void soon.refetch() }}>No se pudieron cargar las cuentas por cobrar.</CardError>}
      {!ready && !failed && <div className={styles.listSkeleton} aria-label="Cargando cuentas por cobrar" />}
      {ready && data.totalElements === 0 && <p className={styles.empty}>Ningún cliente debe facturas.</p>}
      {ready && data.totalElements > 0 && (
        <>
          <dl className={styles.figures}>
            <div>
              <dt>Vencido</dt>
              <dd className={toCents(data.summary.overdue) > 0n ? styles.overdue : undefined}>{formatMoney(data.summary.overdue)}</dd>
            </div>
            <div><dt>Vence en {DUE_SOON_DAYS} días</dt><dd>{formatMoney(dueSoon.summary.outstanding)}</dd></div>
          </dl>
          <ul className={styles.rows} aria-label="Facturas por cobrar">
            {data.items.map((r) => (
              <li key={r.invoiceId}>
                <div>
                  <Link to={`/receivables/${r.invoiceId}`}>{r.customerName}</Link>
                  <small>{r.invoiceNumber} · {r.daysOverdue > 0 ? `venció el ${formatBusinessDate(r.dueDate)}` : `vence el ${formatBusinessDate(r.dueDate)}`}</small>
                </div>
                <div className={styles.rowEnd}>
                  <span className={styles.value}>{formatMoney(r.balance)}</span>
                  {r.daysOverdue > 0 && <Badge tone="danger">{days(r.daysOverdue)} de atraso</Badge>}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
    </Card>
  )
}
