import { Navigate, Outlet } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { NoAccessPage } from '@/pages/pages'
import { PageHeader, Tabs, type TabItem } from '@/shared/ui'

export function TeamPage() {
  const canReadCompany = usePermission('COMPANY_READ')
  const canReadMembers = usePermission('MEMBERS_READ')
  const tabs: TabItem[] = [
    ...(canReadCompany ? [{ to: '/team/company', label: 'Empresa' }] : []),
    ...(canReadMembers ? [{ to: '/team/members', label: 'Miembros' }] : []),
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
  if (canReadCompany) return <Navigate to="/team/company" replace />
  if (canReadMembers) return <Navigate to="/team/members" replace />
  return <NoAccessPage />
}
