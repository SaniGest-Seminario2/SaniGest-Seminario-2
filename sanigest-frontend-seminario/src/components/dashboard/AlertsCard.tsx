import { useState } from 'react'
import { Link } from 'react-router'
import { usePermission } from '@/hooks/company/usePermission'
import { useGetCustomerQuery } from '@/apis/customers/customersApi'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Badge, Button } from '@/components/ui'
import { useGetAlertsQuery } from '@/apis/dashboard/analyticsApi'
import { Card } from './Card'
import { changeOf } from '@/services/dashboard/salesByPeriod'
import type { InactiveCustomer, SalesDrop } from '@/types/dashboard'
import styles from './Dashboard.module.css'

const t = translator('dashboard')
const common = translator('common')

const percent = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 0 })
const COLLAPSED = 3

function SalesDropAlert({ drop }: { drop: SalesDrop }) {
  const change = Math.abs(changeOf(drop.total, drop.expected) ?? 0)
  return (
    <li>
      <div className={styles.alertHead}>
        <Badge tone="danger">{t('salesDrop')}</Badge>
        <strong>{t('belowUsual', { percent: percent.format(change) })}</strong>
      </div>
      <p>
        {t('salesDropText', {
          from: formatBusinessDate(drop.period.from), to: formatBusinessDate(drop.period.to), total: formatMoney(drop.total), expected: formatMoney(drop.expected),
        })}
      </p>
    </li>
  )
}

/** Analytics only knows the id: the name is requested from customers. If it cannot be read, the alert is shown anyway. */
function InactiveCustomerAlert({ companyId, customer }: { companyId: number; customer: InactiveCustomer }) {
  const canReadName = usePermission('CUSTOMERS_READ')
  const { canRead: canOpen } = useCustomersAccess()
  const { currentData, isFetching } = useGetCustomerQuery({ companyId, id: customer.customerId }, { skip: !canReadName })
  const name = currentData?.fullName ?? (isFetching ? t('loadingCustomer') : t('unnamedCustomer'))
  return (
    <li>
      <div className={styles.alertHead}>
        <Badge tone="warning">{t('stoppedBuying')}</Badge>
        <strong>{canOpen && currentData ? <Link to={`/customers/${customer.customerId}`}>{name}</Link> : name}</strong>
      </div>
      <p>
        {t('inactiveText', {
          count: customer.usualIntervalDays, since: common('days', { count: customer.daysSince }), date: formatBusinessDate(customer.lastPurchase), total: formatMoney(customer.total),
        })}
      </p>
    </li>
  )
}

/** Alerts as of today: they do not depend on the chosen period, and if they fail they do not affect the rest of the dashboard. */
export function AlertsCard({ companyId }: { companyId: number }) {
  const [showAll, setShowAll] = useState(false)
  const { currentData: alerts, error, refetch } = useGetAlertsQuery({ companyId }, { skip: !companyId })
  const customers = alerts?.inactiveCustomers ?? []
  const visible = showAll ? customers : customers.slice(0, COLLAPSED)
  const hidden = alerts ? alerts.inactiveCustomerCount - customers.length : 0
  const isEmpty = alerts !== undefined && !alerts.salesDrop && customers.length === 0
  return (
    <Card title={t('alerts')} subtitle={alerts && t('alertsSubtitle', { date: formatBusinessDate(alerts.asOf) })}
      actions={customers.length > COLLAPSED && (
        <Button variant="link" onClick={() => setShowAll((previous) => !previous)}>
          {showAll ? t('showLess') : t('showCustomers', { n: customers.length })}
        </Button>
      )}>
      {!alerts && !error && <div className={styles.listSkeleton} aria-label={t('loadingAlerts')} />}
      {!alerts && error && (
        <p className={styles.empty}>
          {t('alertsFailed')} <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </p>
      )}
      {isEmpty && (
        <p className={styles.empty}>
          {alerts.salesEvaluated ? t('noAlerts')
            : t('noInactive')}
        </p>
      )}
      {alerts && !isEmpty && (
        <ul className={styles.alerts} aria-label={t('alerts')}>
          {alerts.salesDrop && <SalesDropAlert drop={alerts.salesDrop} />}
          {visible.map((customer) => <InactiveCustomerAlert key={customer.customerId} companyId={companyId} customer={customer} />)}
        </ul>
      )}
      {showAll && hidden > 0 && <p className={styles.note}>{t('moreHidden', { n: hidden })}</p>}
      {alerts && !alerts.salesEvaluated && (
        <p className={styles.note}>{t('noHistory')}</p>
      )}
    </Card>
  )
}
