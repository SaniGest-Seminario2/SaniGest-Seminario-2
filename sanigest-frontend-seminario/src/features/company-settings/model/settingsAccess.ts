import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CompanySettingsAccess = {
  /** El flag está activo y la membresía puede ver la configuración. */
  canRead: boolean
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a la configuración (permisos de Company Service: OWNER y ADMIN leen y editan;
 * ACCOUNTANT solo lee). Solo oculta: el backend es la autoridad.
 */
export function useCompanySettingsAccess(): CompanySettingsAccess {
  const canReadSettings = usePermission('COMPANY_SETTINGS_READ')
  const canUpdateSettings = usePermission('COMPANY_SETTINGS_UPDATE')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.companySettings && canReadSettings
  return { canRead, canUpdate: canRead && canUpdateSettings, isLoading }
}
