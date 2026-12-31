import { usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

/**
 * Any member sees the assistant (all the roles have `COMPANY_READ`). What it answers is decided by the server with
 * the permissions of whoever asks.
 */
export function useAssistantAccess(): boolean {
  const member = usePermission('COMPANY_READ')
  return featureFlags.assistant && member
}
