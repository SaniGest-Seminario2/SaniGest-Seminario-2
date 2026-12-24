import { usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

/**
 * El asistente lo ve cualquier miembro (`COMPANY_READ` lo tienen todos los roles). Qué responde lo decide el servidor
 * con los permisos de quien pregunta.
 */
export function useAssistantAccess(): boolean {
  const member = usePermission('COMPANY_READ')
  return featureFlags.assistant && member
}
