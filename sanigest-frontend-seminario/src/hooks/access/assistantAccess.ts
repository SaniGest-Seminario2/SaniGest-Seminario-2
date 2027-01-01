import { usePermission } from '@/hooks/company/usePermission'
import { featureFlags } from '@/shared/config/env'

/**
 * Any member sees the assistant (all the roles have `ASSISTANT_USE`), unless the company turned the module off. What it
 * answers is decided by the server with the permissions of whoever asks.
 */
export function useAssistantAccess(): boolean {
  const canAsk = usePermission('ASSISTANT_USE')
  return featureFlags.assistant && canAsk
}
