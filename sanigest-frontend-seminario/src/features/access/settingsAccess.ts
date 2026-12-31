import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CompanySettingsAccess = {
  /** The flag is active and the membership can see the settings. */
  canRead: boolean
  canUpdate: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to the settings (Company Service permissions: OWNER and ADMIN read and
 * edit;
 * ACCOUNTANT only reads). It only hides: the backend is the authority.
 */
export function useCompanySettingsAccess(): CompanySettingsAccess {
  const canReadSettings = usePermission('COMPANY_SETTINGS_READ')
  const canUpdateSettings = usePermission('COMPANY_SETTINGS_UPDATE')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.companySettings && canReadSettings
  return { canRead, canUpdate: canRead && canUpdateSettings, isLoading }
}
