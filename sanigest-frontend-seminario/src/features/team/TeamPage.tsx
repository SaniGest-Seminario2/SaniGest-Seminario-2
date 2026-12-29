import { Navigate, Outlet } from 'react-router'
import { useCompanySettingsAccess } from '@/features/company-settings/model/settingsAccess'
import { usePermission } from '@/features/company/usePermission'
import { NoAccessPage } from '@/pages/pages'
import { translator } from '@/shared/i18n'
import { PageHeader, Tabs, type TabItem } from '@/shared/ui'

const t = translator('team')

export function TeamPage() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const canReadInvitations = usePermission('INVITATIONS_READ')
  // Incluye el flag VITE_FEATURE_COMPANY_SETTINGS.
  const { canRead: canReadSettings } = useCompanySettingsAccess()
  const canReadReceipts = usePermission('COMPANY_SETTINGS_READ')
  const canReadSubscription = usePermission('SUBSCRIPTION_READ')
  // Orden de la maqueta: Mi empresa · Configuración · Usuarios · Invitaciones. Comprobantes y Suscripción se añadieron después.
  const tabs: TabItem[] = [
    ...(canReadCompany ? [{ to: '/team/company', label: t('myCompany') }] : []),
    ...(canReadSettings ? [{ to: '/team/settings', label: t('settings') }] : []),
    ...(canReadReceipts ? [{ to: '/team/receipts', label: t('receipts') }] : []),
    ...(canReadSubscription ? [{ to: '/team/subscription', label: t('subscription') }] : []),
    ...(canReadMembers ? [{ to: '/team/members', label: t('users') }] : []),
    ...(canReadInvitations ? [{ to: '/team/invitations', label: t('invitations') }] : []),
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

/** `/team` abre la primera pestaña permitida. */
export function TeamIndexRedirect() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const canReadInvitations = usePermission('INVITATIONS_READ')
  if (canReadCompany) return <Navigate to="/team/company" replace />
  if (canReadMembers) return <Navigate to="/team/members" replace />
  if (canReadInvitations) return <Navigate to="/team/invitations" replace />
  return <NoAccessPage />
}
