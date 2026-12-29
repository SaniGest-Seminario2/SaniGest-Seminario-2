import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { translator } from '@/shared/i18n'
import { LinkButton } from '@/shared/ui'
import { Card } from './Card'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

/** En lugar de la proyección y las alertas cuando el plan no las incluye. En solo lectura ya avisa el banner. */
export function ProInsightsCard() {
  const { permissions } = useActivePermissions()
  const canSeePlans = usePermission('SUBSCRIPTION_READ')
  if (permissions === null || permissions.readOnly) return null
  return (
    <Card title={t('proTitle')} subtitle={t('proSubtitle')}
      actions={canSeePlans && <LinkButton variant="secondary" to="/team/subscription">{t('viewPlans')}</LinkButton>}>
      <p className={styles.note}>
        {t('proText')}
      </p>
    </Card>
  )
}
