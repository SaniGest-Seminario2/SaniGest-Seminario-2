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
}

export const APP_MODULES: readonly AppModule[] = [
  { to: '/team', label: 'Empresa y equipo', anyOf: ['COMPANY_READ', 'MEMBERS_READ'] },
  { to: '/customers/new', label: 'Nuevo cliente', permission: 'CUSTOMERS_CREATE' },
  { to: '/invitations', label: 'Mis invitaciones' },
]
