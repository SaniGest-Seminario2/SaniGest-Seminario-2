import type { ReactNode } from 'react'
import type { Permission } from '@/shared/types/permissions'
import { Navigate, Outlet } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useAnyPermission, usePermission, useActivePermissions } from '@/features/company/usePermission'
import { NoAccessPage } from '@/pages/pages'
import { Spinner } from '@/shared/ui'

/** Sin empresa activa se va a la bienvenida, que lista las empresas del usuario o le ofrece registrar una. */
const NO_COMPANY_PATH = '/welcome'

export function RootRedirect() {
  const companyId = useAppSelector(selectActiveCompanyId)
  return <Navigate to={companyId !== null ? '/team' : NO_COMPANY_PATH} replace />
}

export function RequireCompany() {
  const companyId = useAppSelector(selectActiveCompanyId)
  return companyId !== null ? <Outlet /> : <Navigate to={NO_COMPANY_PATH} replace />
}

/** Mientras cargan los permisos no se muestra "Sin acceso": sería un falso negativo momentáneo. */
export function RequirePermission({ permission, children }: { permission: Permission | readonly Permission[]; children: ReactNode }) {
  const allowed = usePermission(permission)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  // Dentro del AppLayout: un spinner en línea, no una pantalla completa de carga.
  return isLoading ? <Spinner /> : <NoAccessPage />
}

/** Basta con uno de los permisos (p. ej. `/team`: empresa o miembros). */
export function RequireAnyPermission({ permissions, children }: { permissions: readonly Permission[]; children: ReactNode }) {
  const allowed = useAnyPermission(permissions)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  return isLoading ? <Spinner /> : <NoAccessPage />
}
