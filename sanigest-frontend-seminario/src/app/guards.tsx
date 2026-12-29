import type { ReactNode } from 'react'
import type { Permission } from '@/shared/types/permissions'
import { Navigate, Outlet } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useAnyPermission, usePermission, useActivePermissions } from '@/features/company/usePermission'
import { useCashAccess } from '@/features/cash/model/cashAccess'
import { useDashboardAccess } from '@/features/dashboard/model/dashboardAccess'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { NoAccessPage } from '@/pages/pages'
import { Spinner } from '@/shared/ui'

/** Sin empresa activa se va a la bienvenida, que lista las empresas del usuario o le ofrece registrar una. */
const NO_COMPANY_PATH = '/welcome'

export function RootRedirect() {
  const companyId = useAppSelector(selectActiveCompanyId)
  return companyId !== null ? <HomeRedirect /> : <Navigate to={NO_COMPANY_PATH} replace />
}

/**
 * Inicio según lo que hace cada rol: dashboard (OWNER, ADMIN, ACCOUNTANT, VIEWER), punto de venta (SELLER: vende y cobra), caja
 * (CASHIER), facturación (BILLER) o compras (PURCHASING_MANAGER). Decide por permisos, no por el nombre del rol. Sin ninguno, "Empresa y equipo".
 */
function HomeRedirect() {
  const { isLoading } = useActivePermissions()
  const dashboard = useDashboardAccess().canRead
  const cash = useCashAccess().canOperate
  const { canRead: invoices, canCreate: sells } = useInvoicesAccess()
  const purchases = usePurchasesAccess().canRead
  if (isLoading) return <Spinner />
  const home = dashboard ? '/dashboard' : cash && sells ? '/pos' : cash ? '/cash' : invoices ? '/invoices' : purchases ? '/purchases' : '/team'
  return <Navigate to={home} replace />
}

export function RequireCompany() {
  const companyId = useAppSelector(selectActiveCompanyId)
  return companyId !== null ? <Outlet /> : <Navigate to={NO_COMPANY_PATH} replace />
}

/** Las cuentas de SaniGest no registran empresas (el servidor también lo rechaza): se usa una cuenta normal. */
export function CompanyAccountOnly({ children }: { children: ReactNode }) {
  return usePlatformAccess() === 'none' ? children : <Navigate to={NO_COMPANY_PATH} replace />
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
