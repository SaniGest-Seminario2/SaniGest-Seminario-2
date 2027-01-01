import type { ReactNode } from 'react'
import type { CompanyModule } from '@/types/company'
import type { Permission } from '@/types/permissions'
import { Navigate, Outlet } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useModuleEnabled } from '@/hooks/company/useModuleEnabled'
import { useAnyPermission, usePermission, useActivePermissions } from '@/hooks/company/usePermission'
import { useCashAccess } from '@/hooks/access/cashAccess'
import { useDashboardAccess } from '@/hooks/access/dashboardAccess'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { usePlatformAccess } from '@/hooks/auth/usePlatformAccess'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { ModuleOffPage, NoAccessPage } from '@/components/common/StatusPages'
import { Spinner } from '@/components/ui'

/** Without an active company it goes to the welcome page, which lists the user's companies or offers to register one. */
const NO_COMPANY_PATH = '/welcome'

export function RootRedirect() {
  const companyId = useActiveCompanyId()
  return companyId !== null ? <HomeRedirect /> : <Navigate to={NO_COMPANY_PATH} replace />
}

/**
 * Home according to what each role does: dashboard (OWNER, ADMIN, ACCOUNTANT, VIEWER), point of sale (SELLER: sells and collects), cash register
 * (CASHIER), invoicing (BILLER) or purchases (PURCHASING_MANAGER). It decides by permissions, not by the role's name. Without any, "Empresa y
 * equipo".
 */
function HomeRedirect() {
  const { isLoading } = useActivePermissions()
  const dashboard = useDashboardAccess().canRead
  const cash = useCashAccess().canOperate
  const { canRead: invoices, canCreate: sells } = useInvoicesAccess()
  const purchases = usePurchasesAccess().canRead
  const pointOfSale = useModuleEnabled('POS')
  if (isLoading) return <Spinner />
  const home = dashboard ? '/dashboard' : cash && sells && pointOfSale ? '/pos' : cash ? '/cash' : invoices ? '/invoices' : purchases ? '/purchases' : '/team'
  return <Navigate to={home} replace />
}

export function RequireCompany() {
  const companyId = useActiveCompanyId()
  return companyId !== null ? <Outlet /> : <Navigate to={NO_COMPANY_PATH} replace />
}

/** Screens of a module with no permission of its own. While the permissions load, each page waits by itself. */
export function RequireModule({ module }: { module: CompanyModule }) {
  const enabled = useModuleEnabled(module)
  const { permissions } = useActivePermissions()
  return enabled || permissions === null ? <Outlet /> : <ModuleOffPage />
}

/** SaniGest accounts do not register companies (the server rejects it too): a normal account is used. */
export function CompanyAccountOnly({ children }: { children: ReactNode }) {
  return usePlatformAccess() === 'none' ? children : <Navigate to={NO_COMPANY_PATH} replace />
}

/** While the permissions load "Sin acceso" is not shown: it would be a momentary false negative. */
export function RequirePermission({ permission, children }: { permission: Permission | readonly Permission[]; children: ReactNode }) {
  const allowed = usePermission(permission)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  // Inside the AppLayout: an inline spinner, not a full loading screen.
  return isLoading ? <Spinner /> : <NoAccessPage />
}

/** One of the permissions is enough (e.g. `/team`: company or members). */
export function RequireAnyPermission({ permissions, children }: { permissions: readonly Permission[]; children: ReactNode }) {
  const allowed = useAnyPermission(permissions)
  const { isLoading } = useActivePermissions()
  if (allowed) return children
  return isLoading ? <Spinner /> : <NoAccessPage />
}
