import { useState } from 'react'
import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { useGetCustomerQuery } from '@/features/customers/api/customersApi'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, Button } from '@/shared/ui'
import { useGetAlertsQuery } from './api/analyticsApi'
import { Card } from './Card'
import { changeOf } from './model/days'
import type { InactiveCustomer, SalesDrop } from './model/types'
import styles from './Dashboard.module.css'

const percent = new Intl.NumberFormat('es-DO', { style: 'percent', maximumFractionDigits: 0 })
const COLLAPSED = 3

function SalesDropAlert({ drop }: { drop: SalesDrop }) {
  const change = Math.abs(changeOf(drop.total, drop.expected) ?? 0)
  return (
    <li>
      <div className={styles.alertHead}>
        <Badge tone="danger">Caída de ventas</Badge>
        <strong>{percent.format(change)} menos de lo habitual</strong>
      </div>
      <p>
        Del {formatBusinessDate(drop.period.from)} al {formatBusinessDate(drop.period.to)} se vendieron {formatMoney(drop.total)};
        al ritmo de las semanas anteriores serían {formatMoney(drop.expected)}.
      </p>
    </li>
  )
}

/** Analítica solo conoce el id: el nombre se pide a clientes. Si no se puede leer, la alerta se muestra igual. */
function InactiveCustomerAlert({ companyId, customer: c }: { companyId: number; customer: InactiveCustomer }) {
  const canReadName = usePermission('CUSTOMERS_READ')
  const { canRead: canOpen } = useCustomersAccess()
  const { currentData, isFetching } = useGetCustomerQuery({ companyId, id: c.customerId }, { skip: !canReadName })
  const name = currentData?.fullName ?? (isFetching ? 'Cargando cliente…' : 'Cliente sin nombre disponible')
  return (
    <li>
      <div className={styles.alertHead}>
        <Badge tone="warning">Dejó de comprar</Badge>
        <strong>{canOpen && currentData ? <Link to={`/customers/${c.customerId}`}>{name}</Link> : name}</strong>
      </div>
      <p>
        {c.daysSince} días sin comprar (última compra: {formatBusinessDate(c.lastPurchase)}); antes compraba
        cada {c.usualIntervalDays === 1 ? 'día' : `${c.usualIntervalDays} días`}. {formatMoney(c.total)} en el último año.
      </p>
    </li>
  )
}

/** Alertas a hoy: no dependen del período elegido, y si fallan no afectan al resto del dashboard. */
export function AlertsCard({ companyId }: { companyId: number }) {
  const [showAll, setShowAll] = useState(false)
  const { currentData: alerts, error, refetch } = useGetAlertsQuery({ companyId }, { skip: !companyId })
  const customers = alerts?.inactiveCustomers ?? []
  const visible = showAll ? customers : customers.slice(0, COLLAPSED)
  const hidden = alerts ? alerts.inactiveCustomerCount - customers.length : 0
  const isEmpty = alerts !== undefined && !alerts.salesDrop && customers.length === 0
  return (
    <Card title="Alertas" subtitle={alerts && `Al ${formatBusinessDate(alerts.asOf)} · no dependen del período elegido`}
      actions={customers.length > COLLAPSED && (
        <Button variant="link" onClick={() => setShowAll((v) => !v)}>
          {showAll ? 'Ver menos' : `Ver ${customers.length} clientes`}
        </Button>
      )}>
      {!alerts && !error && <div className={styles.listSkeleton} aria-label="Cargando alertas" />}
      {!alerts && error && (
        <p className={styles.empty}>
          No se pudieron cargar las alertas. <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </p>
      )}
      {isEmpty && (
        <p className={styles.empty}>
          {alerts.salesEvaluated ? 'Sin alertas: las ventas siguen su ritmo y ningún cliente habitual dejó de comprar.'
            : 'Ningún cliente habitual dejó de comprar.'}
        </p>
      )}
      {alerts && !isEmpty && (
        <ul className={styles.alerts} aria-label="Alertas">
          {alerts.salesDrop && <SalesDropAlert drop={alerts.salesDrop} />}
          {visible.map((c) => <InactiveCustomerAlert key={c.customerId} companyId={companyId} customer={c} />)}
        </ul>
      )}
      {showAll && hidden > 0 && <p className={styles.note}>Y {hidden} más: se muestran los que más compraban.</p>}
      {alerts && !alerts.salesEvaluated && (
        <p className={styles.note}>Aún no hay historial suficiente para detectar caídas de ventas.</p>
      )}
    </Card>
  )
}
