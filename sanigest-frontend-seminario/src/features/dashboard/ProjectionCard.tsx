import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button } from '@/shared/ui'
import { useGetSalesProjectionQuery } from './api/analyticsApi'
import { Card } from './Card'
import { changeOf } from './model/days'
import styles from './Dashboard.module.css'

const percent = new Intl.NumberFormat('es-DO', { style: 'percent', maximumFractionDigits: 1, signDisplay: 'exceptZero' })
const monthName = new Intl.DateTimeFormat('es-DO', { month: 'long', year: 'numeric', timeZone: 'UTC' })

/** Cierre estimado del mes en curso: no depende del período elegido, y si falla no afecta al resto del dashboard. */
export function ProjectionCard({ companyId }: { companyId: number }) {
  const { currentData: p, error, refetch } = useGetSalesProjectionQuery({ companyId }, { skip: !companyId })
  const projected = p ? Number(p.projected) : 0
  const progress = projected > 0 ? Math.min(1, Number(p!.actual) / projected) : 0
  const change = p?.projected ? changeOf(p.projected, p.previousMonth) : null
  return (
    <Card title="Proyección de ventas del mes"
      subtitle={p && `${monthName.format(new Date(`${p.month.from}T00:00:00Z`))} · no depende del período elegido`}>
      {!p && !error && <div className={styles.skeleton} aria-label="Cargando proyección" />}
      {!p && error && (
        <p className={styles.empty}>
          No se pudo cargar la proyección. <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </p>
      )}
      {p && p.projected === null && (
        <p className={styles.empty}>
          Aún no hay historial suficiente para proyectar: se necesitan 14 días desde la primera venta.
          Vendido este mes: {formatMoney(p.actual)}.
        </p>
      )}
      {p && p.projected !== null && (
        <div className={styles.projection}>
          <div className={styles.projectionTotal}>
            <small>Cierre estimado</small>
            <strong>{formatMoney(p.projected)}</strong>
            {change !== null && (
              <span className={styles.changeNone}>{percent.format(change)} vs. mes anterior ({formatMoney(p.previousMonth)})</span>
            )}
          </div>
          <div>
            <div className={styles.hbarHead}>
              <span>Vendido al {formatBusinessDate(p.asOf)}</span>
              <span className={styles.value}>{formatMoney(p.actual)}</span>
            </div>
            <span className={styles.track}>
              {progress > 0 && <span className={styles.fill} style={{ width: `${progress * 100}%` }} />}
            </span>
          </div>
          <p className={styles.note}>
            Estimación: lo vendido más el promedio por día de la semana de los últimos {p.historyDays} días. No considera
            temporadas ni feriados.
          </p>
        </div>
      )}
    </Card>
  )
}
