import { Navigate, Outlet } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { NoAccessPage } from '@/pages/pages'
import { PageHeader, Tabs, type TabItem } from '@/shared/ui'

export function TeamPage() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const canReadInvitations = usePermission('INVITATIONS_READ')
  const tabs: TabItem[] = [
    ...(canReadCompany ? [{ to: '/team/company', label: 'Mi empresa' }] : []),
    ...(canReadMembers ? [{ to: '/team/members', label: 'Usuarios' }] : []),
    ...(canReadInvitations ? [{ to: '/team/invitations', label: 'Invitaciones' }] : []),
  ]
  return (
    <>
      <PageHeader title="Empresa y equipo" description="Administra tu organización y sus accesos." />
      <Tabs label="Empresa y equipo" items={tabs}>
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
