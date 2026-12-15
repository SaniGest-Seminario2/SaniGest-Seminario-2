import type { ReactNode } from 'react'
import type { Permission } from '@/shared/types/permissions'
import { Navigate, Outlet } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useAnyPermission, usePermission, useActivePermissions } from '@/features/company/usePermission'
import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { NoAccessPage } from '@/pages/pages'
import { LoadingScreen } from '@/shared/ui/screens'

/** A dónde ir sin empresa activa: sin membresías activas, a la bienvenida; con alguna, a elegir. */
export function useNoCompanyDestination(): string | null {
  const { data } = useGetMyCompaniesQuery()
  if (data === undefined) return null
  return data.some((c) => c.membershipStatus === 'ACTIVE') ? '/select-company' : '/welcome'
}

export function RootRedirect() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const destination = useNoCompanyDestination()
  if (companyId !== null) return <Navigate to="/team" replace />
  return destination === null ? <LoadingScreen /> : <Navigate to={destination} replace />
}

export function RequireCompany() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const destination = useNoCompanyDestination()
  if (companyId !== null) return <Outlet />
  return destination === null ? <LoadingScreen /> : <Navigate to={destination} replace />
}

/** Mientras cargan los permisos no se muestra "Sin acceso": sería un falso negativo momentáneo. */
export function RequirePermission({ permission, children }: { permission: Permission | readonly Permission[]; children: ReactNode }) {
  const allowed = usePermission(permission)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  return isLoading ? <LoadingScreen /> : <NoAccessPage />
}

/** Basta con uno de los permisos (p. ej. `/team`: empresa o miembros). */
export function RequireAnyPermission({ permissions, children }: { permissions: readonly Permission[]; children: ReactNode }) {
  const allowed = useAnyPermission(permissions)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  return isLoading ? <LoadingScreen /> : <NoAccessPage />
}
