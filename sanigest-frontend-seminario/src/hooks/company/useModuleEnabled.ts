import type { CompanyModule } from '@/types/company'
import { useActivePermissions } from './usePermission'

/**
 * Whether the active company has the module on. Like `usePermission`, it is denied while the permissions load. It is for the
 * screens without a permission of their own; for the rest, the permission is already missing.
 */
export function useModuleEnabled(module: CompanyModule): boolean {
  const { permissions } = useActivePermissions()
  // A server from before the modules does not send the list: everything is on.
  const disabled: readonly string[] | undefined = permissions?.disabledModules
  return permissions !== null && !disabled?.includes(module)
}
