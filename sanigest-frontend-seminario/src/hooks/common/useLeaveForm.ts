import { useLocation, useNavigate } from 'react-router'
import type { FromList } from '@/shared/lib/recordNavigation'

/** "Cancelar" of a creation: it returns to the list it came from or, if it was not reached from it, to the previous screen. */
export function useLeaveForm(listPath: string): () => void {
  const navigate = useNavigate()
  const location = useLocation()
  return () => {
    // If it was reached from the list, it returns to it (with its filters) even if there is history in between.
    const from = (location.state as Partial<FromList> | null)?.from
    if (typeof from === 'string' && from.startsWith(listPath)) {
      void navigate(from)
      return
    }
    // Without its own history (new tab, direct link) it returns to the home page.
    const historyIndex = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (historyIndex > 0) void navigate(-1)
    else void navigate('/')
  }
}
