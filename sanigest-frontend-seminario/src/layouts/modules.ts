import type { IconDefinition } from '@fortawesome/fontawesome-svg-core'
import {
  faArrowDown, faArrowUp, faBagShopping, faBox, faBuilding, faBuildingColumns, faCartShopping, faCashRegister, faChartLine, faReceipt, faRightLeft, faTableCellsLarge, faTruck,
  faUserPlus, faUsers, faWallet,
} from '@fortawesome/free-solid-svg-icons'
import { useCashAccess } from '@/features/cash/model/cashAccess'
import { useDashboardAccess } from '@/features/dashboard/model/dashboardAccess'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { useMovementsAccess } from '@/features/movements/model/movementsAccess'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { useReportsAccess } from '@/features/reports/model/reportsAccess'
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
  /** Título bajo el que aparece en el menú. Los de un mismo grupo van seguidos en la lista. */
  group?: string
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
const usePosVisible = () => useInvoicesAccess().canCreate
const useReceivablesVisible = () => useReceivablesAccess().canRead
const usePayablesVisible = () => usePayablesAccess().canRead
const useMovementsVisible = () => useMovementsAccess().canRead
const useReportsVisible = () => useReportsAccess().canRead
const useCashVisible = () => useCashAccess().canOperate
/** Sin operar caja (ACCOUNTANT): el menú lleva directo al historial de turnos. */
const useCashSessionsVisible = () => {
  const { canOperate, canReadAll } = useCashAccess()
  return canReadAll && !canOperate
}

/**
 * Único orden del menú, agrupado por lo que se hace en cada pantalla: vender, cobrar lo que deben, comprar y pagar, los
 * registros que se usan en todo eso, el dinero, los reportes (solo consulta) y la empresa. El header usa estos textos.
 */
export const APP_MODULES: readonly AppModule[] = [
  // Detrás de VITE_FEATURE_DASHBOARD y REPORTS_READ (lo decide `useDashboardAccess`).
  { to: '/dashboard', label: 'Dashboard', icon: faTableCellsLarge, useVisible: useDashboardVisible },
  // Detrás de VITE_FEATURE_INVOICES: emite facturas, así que exige lo mismo que crearlas.
  { to: '/pos', label: 'Punto de venta', icon: faCashRegister, group: 'Vender', useVisible: usePosVisible },
  // Detrás de VITE_FEATURE_INVOICES e INVOICES_READ (lo decide `useInvoicesAccess`).
  { to: '/invoices', label: 'Facturación', icon: faReceipt, group: 'Vender', useVisible: useInvoicesVisible },
  // Detrás de VITE_FEATURE_CASH y PAYMENTS_CREATE o el historial de todos (lo decide `useCashAccess`): nunca se ven las dos.
  { to: '/cash', label: 'Caja', icon: faWallet, group: 'Cobrar', useVisible: useCashVisible },
  { to: '/cash/sessions', label: 'Caja', icon: faWallet, group: 'Cobrar', useVisible: useCashSessionsVisible },
  // Detrás de VITE_FEATURE_RECEIVABLES y RECEIVABLES_READ (lo decide `useReceivablesAccess`).
  { to: '/receivables', label: 'Cuentas por cobrar', icon: faArrowDown, group: 'Cobrar', useVisible: useReceivablesVisible },
  // Detrás de VITE_FEATURE_PURCHASES y PURCHASES_READ o EXPENSES_READ (lo decide `usePurchasesAccess`).
  { to: '/purchases', label: 'Compras y gastos', icon: faBagShopping, group: 'Comprar y pagar', useVisible: usePurchasesVisible },
  // Detrás de VITE_FEATURE_PAYABLES y PAYABLES_READ (lo decide `usePayablesAccess`).
  { to: '/payables', label: 'Cuentas por pagar', icon: faArrowUp, group: 'Comprar y pagar', useVisible: usePayablesVisible },
  // Detrás de VITE_FEATURE_CUSTOMERS (encendido por defecto) y CUSTOMERS_READ. Sin el listado, el menú lleva directo al alta.
  { to: '/customers', label: 'Clientes', icon: faUsers, group: 'Catálogo', useVisible: useCustomersVisible },
  { to: '/customers/new', label: 'Nuevo cliente', icon: faUserPlus, group: 'Catálogo', useVisible: useNewCustomerVisible },
  // Detrás de VITE_FEATURE_SUPPLIERS y SUPPLIERS_READ (lo decide `useSuppliersAccess`). `/suppliers/...` comparte la miga.
  { to: '/suppliers', label: 'Proveedores', icon: faTruck, group: 'Catálogo', useVisible: useSuppliersVisible },
  // Detrás de VITE_FEATURE_PRODUCTS y PRODUCTS_READ (lo decide `useProductsAccess`).
  { to: '/products', label: 'Productos y servicios', icon: faBox, group: 'Catálogo', useVisible: useProductsVisible },
  // Detrás de VITE_FEATURE_MOVEMENTS y FINANCE_READ (lo decide `useMovementsAccess`), las dos.
  { to: '/movements', label: 'Ingresos y egresos', icon: faRightLeft, group: 'Dinero', useVisible: useMovementsVisible },
  { to: '/movements/reconciliation', label: 'Conciliación bancaria', icon: faBuildingColumns, group: 'Dinero', useVisible: useMovementsVisible },
  // Detrás de VITE_FEATURE_SALES y SALES_READ (lo decide `useSalesAccess`). Solo consulta: se vende en Vender.
  { to: '/sales', label: 'Ventas', icon: faCartShopping, group: 'Reportes', useVisible: useSalesVisible },
  // Detrás de VITE_FEATURE_REPORTS, REPORTS_READ y FINANCE_READ (lo decide `useReportsAccess`).
  { to: '/reports', label: 'Reportes financieros', icon: faChartLine, group: 'Reportes', useVisible: useReportsVisible },
  { to: '/team', label: 'Empresa y equipo', icon: faBuilding, group: 'Administración', anyOf: ['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ'] },
]
