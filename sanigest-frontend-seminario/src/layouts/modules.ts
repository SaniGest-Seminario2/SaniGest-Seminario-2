import type { IconDefinition } from '@fortawesome/fontawesome-svg-core'
import {
  faArrowDown, faArrowUp, faBagShopping, faBox, faBuilding, faBuildingColumns, faCartShopping, faCashRegister, faChartLine, faChartPie, faCoins, faCubes, faDolly,
  faFileInvoiceDollar, faHandHoldingDollar, faReceipt, faRightLeft, faStore, faTableCellsLarge, faTags, faTruck,
  faUserPlus, faUsers, faWallet, faWarehouse, faBoxesStacked,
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
import { translator } from '@/shared/i18n'

const t = translator('layout')

/**
 * Modules of the side menu. Only the ones that have a backend; they are added as they come into existence.
 * `permission` requires that permission; `anyOf`, any of the list (modules with several tabs); without either,
 * anyone with a session sees it.
 */
export type AppModule = {
  to: string
  label: string
  /** Font Awesome 6 icon (solid), the same as the mockup's (`components/sidebar.js`). */
  icon?: IconDefinition
  /** Section of the menu that has to be opened to see it. Those of the same group go one after another in the list. */
  group?: string
  permission?: Permission
  anyOf?: readonly Permission[]
  /** Its own visibility hook (flag + access of the feature). It is called on each render, like any hook. */
  useVisible?: () => boolean
}

const useCustomersVisible = () => useCustomersAccess().canRead
const useNewCustomerVisible = () => {
  const { canCreate, canRead } = useCustomersAccess()
  return canCreate && !canRead
}
const useSuppliersVisible = () => useSuppliersAccess().canRead
const useProductsVisible = () => useProductsAccess().canRead
const useStockVisible = () => useProductsAccess().canSeeHistory
const useStockManaged = () => useProductsAccess().canAdjustStock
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
/** Without operating a cash register (ACCOUNTANT): the menu leads straight to the shift history. */
const useCashSessionsVisible = () => {
  const { canOperate, canReadAll } = useCashAccess()
  return canReadAll && !canOperate
}

/** Icon of each section. A section with a single visible module is not one: its module is shown directly. */
export const GROUP_ICONS: Readonly<Record<string, IconDefinition>> = {
  [t('groupSell')]: faStore,
  [t('groupCollect')]: faHandHoldingDollar,
  [t('groupBuy')]: faFileInvoiceDollar,
  [t('groupCatalog')]: faTags,
  [t('groupInventory')]: faCubes,
  [t('groupMoney')]: faCoins,
  [t('groupReports')]: faChartPie,
}

/**
 * Only order of the menu, grouped by what is done on each screen: selling, collecting what is owed, buying and paying,
 * the records used in all of that, the money, the reports (query only) and the company. The header uses these texts.
 */
export const APP_MODULES: readonly AppModule[] = [
  // Behind VITE_FEATURE_DASHBOARD and REPORTS_READ (`useDashboardAccess` decides it).
  { to: '/dashboard', label: t('dashboard'), icon: faTableCellsLarge, useVisible: useDashboardVisible },
  // Behind VITE_FEATURE_INVOICES: it issues invoices, so it requires the same as creating them.
  { to: '/pos', label: t('pos'), icon: faCashRegister, group: t('groupSell'), useVisible: usePosVisible },
  // Behind VITE_FEATURE_INVOICES and INVOICES_READ (`useInvoicesAccess` decides it).
  { to: '/invoices', label: t('invoicing'), icon: faReceipt, group: t('groupSell'), useVisible: useInvoicesVisible },
  // Behind VITE_FEATURE_CASH and PAYMENTS_CREATE or everyone's history (`useCashAccess` decides it): the two are never seen
  // together.
  { to: '/cash', label: t('cash'), icon: faWallet, group: t('groupCollect'), useVisible: useCashVisible },
  { to: '/cash/sessions', label: t('cash'), icon: faWallet, group: t('groupCollect'), useVisible: useCashSessionsVisible },
  // Behind VITE_FEATURE_RECEIVABLES and RECEIVABLES_READ (`useReceivablesAccess` decides it).
  { to: '/receivables', label: t('receivables'), icon: faArrowDown, group: t('groupCollect'), useVisible: useReceivablesVisible },
  // Behind VITE_FEATURE_PURCHASES and PURCHASES_READ or EXPENSES_READ (`usePurchasesAccess` decides it).
  { to: '/purchases', label: t('purchases'), icon: faBagShopping, group: t('groupBuy'), useVisible: usePurchasesVisible },
  // Behind VITE_FEATURE_PAYABLES and PAYABLES_READ (`usePayablesAccess` decides it).
  { to: '/payables', label: t('payables'), icon: faArrowUp, group: t('groupBuy'), useVisible: usePayablesVisible },
  // Behind VITE_FEATURE_CUSTOMERS (on by default) and CUSTOMERS_READ. Without the list, the menu leads straight to the creation.
  { to: '/customers', label: t('customers'), icon: faUsers, group: t('groupCatalog'), useVisible: useCustomersVisible },
  { to: '/customers/new', label: t('newCustomer'), icon: faUserPlus, group: t('groupCatalog'), useVisible: useNewCustomerVisible },
  // Behind VITE_FEATURE_SUPPLIERS and SUPPLIERS_READ (`useSuppliersAccess` decides it). `/suppliers/...` shares the breadcrumb.
  { to: '/suppliers', label: t('suppliers'), icon: faTruck, group: t('groupCatalog'), useVisible: useSuppliersVisible },
  // Behind VITE_FEATURE_PRODUCTS and PRODUCTS_READ (`useProductsAccess` decides it).
  { to: '/products', label: t('products'), icon: faBox, group: t('groupCatalog'), useVisible: useProductsVisible },
  // Behind VITE_FEATURE_PRODUCTS and INVENTORY_READ. The transfers and the warehouses, in the menu only for whoever can change them.
  { to: '/inventory', label: t('stock'), icon: faBoxesStacked, group: t('groupInventory'), useVisible: useStockVisible },
  { to: '/inventory/transfers', label: t('transfers'), icon: faDolly, group: t('groupInventory'), useVisible: useStockManaged },
  { to: '/inventory/warehouses', label: t('warehouses'), icon: faWarehouse, group: t('groupInventory'), useVisible: useStockManaged },
  // Behind VITE_FEATURE_MOVEMENTS and FINANCE_READ (`useMovementsAccess` decides it), both of them.
  { to: '/movements', label: t('movements'), icon: faRightLeft, group: t('groupMoney'), useVisible: useMovementsVisible },
  { to: '/movements/reconciliation', label: t('reconciliation'), icon: faBuildingColumns, group: t('groupMoney'), useVisible: useMovementsVisible },
  // Behind VITE_FEATURE_SALES and SALES_READ (`useSalesAccess` decides it). Query only: selling is done in Vender.
  { to: '/sales', label: t('sales'), icon: faCartShopping, group: t('groupReports'), useVisible: useSalesVisible },
  // Behind VITE_FEATURE_REPORTS, REPORTS_READ and FINANCE_READ (`useReportsAccess` decides it).
  { to: '/reports', label: t('reports'), icon: faChartLine, group: t('groupReports'), useVisible: useReportsVisible },
  { to: '/team', label: t('team'), icon: faBuilding, group: t('groupAdmin'), anyOf: ['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ'] },
]
