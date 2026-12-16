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

const useSuppliersVisible = () => useSuppliersAccess().canRead

export const APP_MODULES: readonly AppModule[] = [
  { to: '/team', label: 'Empresa y equipo', anyOf: ['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ'] },
  { to: '/customers/new', label: 'Nuevo cliente', permission: 'CUSTOMERS_CREATE' },
  // Detrás de VITE_FEATURE_SUPPLIERS y SUPPLIERS_READ (lo decide `useSuppliersAccess`). `/suppliers/...` comparte la miga.
  { to: '/suppliers', label: 'Proveedores', useVisible: useSuppliersVisible },
]
