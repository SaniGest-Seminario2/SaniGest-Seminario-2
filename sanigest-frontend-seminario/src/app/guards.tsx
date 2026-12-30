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

/** Without an active company it goes to the welcome page, which lists the user's companies or offers to register one. */
const NO_COMPANY_PATH = '/welcome'

export function RootRedirect() {
  const companyId = useAppSelector(selectActiveCompanyId)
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
  if (isLoading) return <Spinner />
  const home = dashboard ? '/dashboard' : cash && sells ? '/pos' : cash ? '/cash' : invoices ? '/invoices' : purchases ? '/purchases' : '/team'
  return <Navigate to={home} replace />
}

export function RequireCompany() {
  const companyId = useAppSelector(selectActiveCompanyId)
  return companyId !== null ? <Outlet /> : <Navigate to={NO_COMPANY_PATH} replace />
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
