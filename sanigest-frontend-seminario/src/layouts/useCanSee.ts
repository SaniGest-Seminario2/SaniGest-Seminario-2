import { useAnyPermission, usePermission } from '@/features/company/usePermission'
import type { AppModule } from './modules'

/** Whether the user can open the module. The caller cannot change the module between renders (use `key`). */
export function useCanSee(module: AppModule): boolean {
  // Both hooks are always called (rules of hooks); the one that applies is used.
  const single = usePermission(module.permission ? [module.permission] : [])
  const any = useAnyPermission(module.anyOf ?? [])
  // The own hook does not change between renders of the same module (the module lists are constants).
  const visible = module.useVisible?.() ?? true
  if (module.useVisible) return visible
  if (module.permission) return single
  if (module.anyOf) return any
  return true
}
