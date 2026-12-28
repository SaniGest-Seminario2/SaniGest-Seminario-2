import { useAnyPermission, usePermission } from '@/features/company/usePermission'
import type { AppModule } from './modules'

/** Si el usuario puede abrir el módulo. Quien lo llama no puede cambiar de módulo entre renders (usar `key`). */
export function useCanSee(module: AppModule): boolean {
  // Ambos hooks se llaman siempre (reglas de hooks); se usa el que corresponda.
  const single = usePermission(module.permission ? [module.permission] : [])
  const any = useAnyPermission(module.anyOf ?? [])
  // El hook propio no cambia entre renders del mismo módulo (las listas de módulos son constantes).
  const visible = module.useVisible?.() ?? true
  if (module.useVisible) return visible
  if (module.permission) return single
  if (module.anyOf) return any
  return true
}
