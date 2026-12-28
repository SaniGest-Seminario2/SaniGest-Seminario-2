import { Link } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, DataTable, PageHeader, Panel, Spinner, type Column } from '@/shared/ui'
import { useGetPlatformSummaryQuery } from './platformApi'
import styles from './platform.module.css'
import type { PlatformMonth, PlatformSummary } from './types'

const MONTHS = ['Enero', 'Febrero', 'Marzo', 'Abril', 'Mayo', 'Junio', 'Julio', 'Agosto', 'Septiembre', 'Octubre', 'Noviembre', 'Diciembre']

/** `2026-12` → "Diciembre 2026". */
const monthLabel = (month: string) => `${MONTHS[Number(month.slice(5)) - 1]} ${month.slice(0, 4)}`

const COLUMNS: readonly Column<PlatformMonth>[] = [
  { key: 'month', header: 'Mes', render: (m) => monthLabel(m.month) },
  { key: 'new', header: 'Empresas nuevas', render: (m) => m.newCompanies },
  { key: 'cancellations', header: 'Cancelaciones', render: (m) => m.cancellations },
  { key: 'collected', header: 'Cobrado', align: 'end', render: (m) => formatMoney(m.collected) },
]

export function PlatformSummaryPage() {
  const { data, error, refetch } = useGetPlatformSummaryQuery(undefined, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title="Resumen" description="Cómo va SaniGest: empresas, ingresos y pruebas." />
      {data ? <SummaryView summary={data} /> : error
        ? (
          <Alert variant="error">
            <p>{getErrorMessage(error)}</p>
            <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
          </Alert>
        )
        : <Spinner label="Cargando resumen…" />}
    </>
  )
}

function SummaryView({ summary: s }: { summary: PlatformSummary }) {
  const current = s.months[s.months.length - 1]
  return (
    <>
      <section className={styles.cards} aria-label="Empresas">
        <StatusCard to="ACTIVE" label="Activas" value={s.statuses.ACTIVE} />
        <StatusCard to="TRIAL" label="En prueba" value={s.statuses.TRIAL} />
        <StatusCard to="PAST_DUE" label="Pago pendiente" value={s.statuses.PAST_DUE} />
        <StatusCard to="READ_ONLY" label="Vencidas" value={s.statuses.READ_ONLY} />
        <StatusCard to="CANCELED" label="Canceladas" value={s.statuses.CANCELED} />
        <StatusCard to="SUSPENDED" label="Suspendidas" value={s.statuses.SUSPENDED} />
      </section>
      <section className={styles.cards} aria-label="Ingresos y pruebas">
        <div>
          <small>Ingreso mensual esperado</small>
          <strong>{formatMoney(s.expectedMonthly)}</strong>
          <span>Si renuevan todas las que tienen la renovación activa</span>
        </div>
        <div>
          <small>Cobrado este mes</small>
          <strong>{formatMoney(current.collected)}</strong>
        </div>
        <div>
          <small>Pruebas que terminan pagando</small>
          <strong>{s.finishedTrials === 0 ? '—' : `${Math.round((s.convertedTrials * 100) / s.finishedTrials)}%`}</strong>
          <span>{s.finishedTrials === 0 ? 'Aún no termina ninguna' : `${s.convertedTrials} de ${s.finishedTrials} pruebas terminadas`}</span>
        </div>
        <Link to="/platform/subscriptions?view=TRIAL_ENDING">
          <small>Pruebas por vencer</small>
          <strong>{s.endingTrials}</strong>
          <span>En los próximos 7 días</span>
        </Link>
        <Link to="/platform/subscriptions?view=RENEWAL_FAILED">
          <small>Renovaciones fallidas</small>
          <strong className={s.failedRenewals > 0 ? styles.danger : undefined}>{s.failedRenewals}</strong>
          <span>Tarjeta rechazada y sin pagar</span>
        </Link>
      </section>
      <Panel>
        <h2 className={styles.heading}>Últimos seis meses</h2>
        <DataTable caption="Últimos seis meses" columns={COLUMNS} rows={[...s.months].reverse()} rowKey={(m) => m.month} />
      </Panel>
    </>
  )
}

function StatusCard({ to, label, value }: { to: string; label: string; value: number }) {
  return (
    <Link to={`/platform/companies?status=${to}`}>
      <small>{label}</small>
      <strong>{value}</strong>
    </Link>
  )
}
