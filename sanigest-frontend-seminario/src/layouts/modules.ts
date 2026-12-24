import type { IconDefinition } from '@fortawesome/fontawesome-svg-core'
import { faBagShopping, faTableCellsLarge, faBox, faBuilding, faCashRegister, faCartShopping, faFileInvoiceDollar, faReceipt, faTruck, faUsers, faWallet } from '@fortawesome/free-solid-svg-icons'
import { useCashAccess } from '@/features/cash/model/cashAccess'
import { useDashboardAccess } from '@/features/dashboard/model/dashboardAccess'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { useSalesAccess } from '@/features/sales/model/salesAccess'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import type { Permission } from '@/shared/types/permissions'

/**
 * Módulos del menú lateral. Solo los que tienen backend; se agregan a medida que existan. `permission` exige ese
 * permiso; `anyOf`, alguno de la lista (módulos con varias pestañas); sin ninguno, cualquiera con sesión lo ve.
 */
export type AppModule = {
  to: string
  label: string
  /** Icono de Font Awesome 6 (solid), el mismo de la maqueta (`components/sidebar.js`). */
  icon?: IconDefinition
  permission?: Permission
  anyOf?: readonly Permission[]
  /** Hook de visibilidad propio (flag + acceso de la feature). Se llama en cada render, como cualquier hook. */
  useVisible?: () => boolean
}

const useCustomersVisible = () => useCustomersAccess().canRead
const useNewCustomerVisible = () => {
  const { canCreate, canRead } = useCustomersAccess()
  return canCreate && !canRead
}
const useSuppliersVisible = () => useSuppliersAccess().canRead
const useProductsVisible = () => useProductsAccess().canRead
const usePurchasesVisible = () => usePurchasesAccess().canRead
const useDashboardVisible = () => useDashboardAccess().canRead
const useSalesVisible = () => useSalesAccess().canRead
const useInvoicesVisible = () => useInvoicesAccess().canRead
const useReceivablesVisible = () => useReceivablesAccess().canRead
const usePayablesVisible = () => usePayablesAccess().canRead
const useCashVisible = () => useCashAccess().canOperate
/** Sin operar caja (ACCOUNTANT): el menú lleva directo al historial de turnos. */
const useCashSessionsVisible = () => {
  const { canOperate, canReadAll } = useCashAccess()
  return canReadAll && !canOperate
}

/*
 * Iconos de la maqueta para los módulos que aún no tienen backend (no se agregan al menú hasta que existan):
 * Ingresos y egresos faRightLeft · Reportes financieros faChartLine
 */
export const APP_MODULES: readonly AppModule[] = [
  // Detrás de VITE_FEATURE_DASHBOARD y REPORTS_READ (lo decide `useDashboardAccess`). Primero, como en la maqueta.
  { to: '/dashboard', label: 'Dashboard', icon: faTableCellsLarge, useVisible: useDashboardVisible },
  { to: '/team', label: 'Empresa y equipo', icon: faBuilding, anyOf: ['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ'] },
  // Detrás de VITE_FEATURE_SALES y SALES_READ (lo decide `useSalesAccess`). Antes de Facturación, como en la maqueta.
  { to: '/sales', label: 'Ventas', icon: faBagShopping, useVisible: useSalesVisible },
  // Detrás de VITE_FEATURE_INVOICES e INVOICES_READ (lo decide `useInvoicesAccess`). En la maqueta va tras el Dashboard.
  { to: '/invoices', label: 'Facturación', icon: faReceipt, useVisible: useInvoicesVisible },
  // Detrás de VITE_FEATURE_RECEIVABLES y RECEIVABLES_READ (lo decide `useReceivablesAccess`).
  { to: '/receivables', label: 'Cuentas por cobrar', icon: faWallet, useVisible: useReceivablesVisible },
  // Detrás de VITE_FEATURE_PAYABLES y PAYABLES_READ. La maqueta usa faArrowUp; faWallet ya es de Cobrar.
  { to: '/payables', label: 'Cuentas por pagar', icon: faFileInvoiceDollar, useVisible: usePayablesVisible },
  // Detrás de VITE_FEATURE_CASH y PAYMENTS_CREATE o el historial de todos (lo decide `useCashAccess`).
  { to: '/cash', label: 'Caja', icon: faCashRegister, useVisible: useCashVisible },
  { to: '/cash/sessions', label: 'Caja', icon: faCashRegister, useVisible: useCashSessionsVisible },
  // Detrás de VITE_FEATURE_CUSTOMERS (encendido por defecto) y CUSTOMERS_READ. Sin el listado, el menú lleva directo al alta.
  { to: '/customers', label: 'Clientes', icon: faUsers, useVisible: useCustomersVisible },
  { to: '/customers/new', label: 'Nuevo cliente', icon: faUsers, useVisible: useNewCustomerVisible },
  // Detrás de VITE_FEATURE_SUPPLIERS y SUPPLIERS_READ (lo decide `useSuppliersAccess`). `/suppliers/...` comparte la miga.
  { to: '/suppliers', label: 'Proveedores', icon: faTruck, useVisible: useSuppliersVisible },
  // Detrás de VITE_FEATURE_PRODUCTS y PRODUCTS_READ (lo decide `useProductsAccess`).
  { to: '/products', label: 'Productos y servicios', icon: faBox, useVisible: useProductsVisible },
  // Detrás de VITE_FEATURE_PURCHASES y PURCHASES_READ o EXPENSES_READ (lo decide `usePurchasesAccess`).
  { to: '/purchases', label: 'Compras y gastos', icon: faCartShopping, useVisible: usePurchasesVisible },
]
