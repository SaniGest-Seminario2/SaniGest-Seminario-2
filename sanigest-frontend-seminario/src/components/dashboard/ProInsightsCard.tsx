import { useActivePermissions, usePermission } from '@/hooks/company/usePermission'
import { translator } from '@/shared/i18n'
import { LinkButton } from '@/components/ui'
import { Card } from './Card'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

/** Instead of the projection and the alerts when the plan does not include them. In read-only mode the banner already says so. */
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
