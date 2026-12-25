import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { LinkButton } from '@/shared/ui'
import { Card } from './Card'
import styles from './Dashboard.module.css'

/** En lugar de la proyección y las alertas cuando el plan no las incluye. En solo lectura ya avisa el banner. */
export function ProInsightsCard() {
  const { permissions } = useActivePermissions()
  const canSeePlans = usePermission('SUBSCRIPTION_READ')
  if (permissions === null || permissions.readOnly) return null
  return (
    <Card title="Proyección y alertas de ventas" subtitle="Incluido en el plan Pro"
      actions={canSeePlans && <LinkButton variant="secondary" to="/team/subscription">Ver planes</LinkButton>}>
      <p className={styles.note}>
        Estima cómo cerrará el mes y avisa cuando bajan las ventas o un cliente habitual deja de comprar.
      </p>
    </Card>
  )
}
