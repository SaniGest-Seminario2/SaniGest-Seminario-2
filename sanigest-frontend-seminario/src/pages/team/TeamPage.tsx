import { Navigate, Outlet } from 'react-router'
import { useCompanySettingsAccess } from '@/hooks/access/settingsAccess'
import { usePermission } from '@/hooks/company/usePermission'
import { NoAccessPage } from '@/components/common/StatusPages'
import { translator } from '@/shared/i18n'
import { PageHeader, Tabs, type TabItem } from '@/components/ui'

const t = translator('team')
const audit = translator('audit')

export function TeamPage() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const canReadInvitations = usePermission('INVITATIONS_READ')
  // Includes the VITE_FEATURE_COMPANY_SETTINGS flag.
  const { canRead: canReadSettings } = useCompanySettingsAccess()
  const canReadModules = usePermission('COMPANY_SETTINGS_READ')
  const canReadReceipts = usePermission(['COMPANY_SETTINGS_READ', 'DGII_MODULES'])
  const canReadSubscription = usePermission('SUBSCRIPTION_READ')
  const canReadAudit = usePermission('AUDIT_READ')
  // The mockup's order: Mi empresa · Configuración · Usuarios · Invitaciones. The others were added later.
  const tabs: TabItem[] = [
    ...(canReadCompany ? [{ to: '/team/company', label: t('myCompany') }] : []),
    ...(canReadSettings ? [{ to: '/team/settings', label: t('settings') }] : []),
    ...(canReadModules ? [{ to: '/team/modules', label: t('modules') }] : []),
    ...(canReadReceipts ? [{ to: '/team/receipts', label: t('receipts') }] : []),
    ...(canReadSubscription ? [{ to: '/team/subscription', label: t('subscription') }] : []),
    ...(canReadMembers ? [{ to: '/team/members', label: t('users') }] : []),
    ...(canReadInvitations ? [{ to: '/team/invitations', label: t('invitations') }] : []),
    ...(canReadAudit ? [{ to: '/team/audit', label: audit('title') }] : []),
  ]
  return (
    <>
      <PageHeader title={t('title')} description={t('description')} />
      <Tabs label={t('title')} items={tabs}>
        <Outlet />
      </Tabs>
    </>
  )
}

/** `/team` opens the first allowed tab. */
export function TeamIndexRedirect() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const canReadInvitations = usePermission('INVITATIONS_READ')
  if (canReadCompany) return <Navigate to="/team/company" replace />
  if (canReadMembers) return <Navigate to="/team/members" replace />
  if (canReadInvitations) return <Navigate to="/team/invitations" replace />
  return <NoAccessPage />
}
