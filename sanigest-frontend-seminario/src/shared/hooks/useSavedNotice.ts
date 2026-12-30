import { useEffect, useState } from 'react'
import { useLocation, useNavigate } from 'react-router'
import type { SavedState } from '@/shared/lib/recordNavigation'

/**
 * True if the record was reached right after saving. The notice is removed from the history so that it does not
 * reappear when reloading or going back; the rest of the state (the list's URL) is kept.
 */
export function useSavedNotice(): boolean {
  const { pathname, search, state } = useLocation()
  const navigate = useNavigate()
  const pending = (state as SavedState | null)?.saved === true
  const [saved] = useState(pending)
  useEffect(() => {
    if (!pending) return
    const rest = { ...(state as Record<string, unknown>) }
    delete rest.saved
    delete rest.leaveConfirmed
    void navigate(pathname + search, { replace: true, state: rest })
  }, [pending, pathname, search, state, navigate])
  return saved
}
