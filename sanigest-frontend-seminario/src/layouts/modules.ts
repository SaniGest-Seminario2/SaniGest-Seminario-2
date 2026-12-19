import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import type { Permission } from '@/shared/types/permissions'

/**
 * Módulos del menú lateral. Solo los que tienen backend; se agregan a medida que existan. `permission` exige ese
 * permiso; `anyOf`, alguno de la lista (módulos con varias pestañas); sin ninguno, cualquiera con sesión lo ve.
 */
export type AppModule = {
  to: string
  label: string
  icon?: string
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

export const APP_MODULES: readonly AppModule[] = [
  { to: '/team', label: 'Empresa y equipo', anyOf: ['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ'] },
  // Detrás de VITE_FEATURE_CUSTOMERS y CUSTOMERS_READ. Sin el listado, el menú lleva directo al alta.
  { to: '/customers', label: 'Clientes', useVisible: useCustomersVisible },
  { to: '/customers/new', label: 'Nuevo cliente', useVisible: useNewCustomerVisible },
  // Detrás de VITE_FEATURE_SUPPLIERS y SUPPLIERS_READ (lo decide `useSuppliersAccess`). `/suppliers/...` comparte la miga.
  { to: '/suppliers', label: 'Proveedores', useVisible: useSuppliersVisible },
  // Detrás de VITE_FEATURE_PRODUCTS y PRODUCTS_READ (lo decide `useProductsAccess`).
  { to: '/products', label: 'Productos y servicios', useVisible: useProductsVisible },
]
