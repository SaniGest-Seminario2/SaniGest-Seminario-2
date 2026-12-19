import { useEffect, useState } from 'react'
import { useLocation, useNavigate } from 'react-router'
import type { SavedState } from '@/shared/lib/recordNavigation'

/**
 * True si se llegó a la ficha justo después de guardar. El aviso se quita del historial para que no reaparezca al
 * recargar ni al volver atrás; el resto del estado (la URL del listado) se conserva.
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
