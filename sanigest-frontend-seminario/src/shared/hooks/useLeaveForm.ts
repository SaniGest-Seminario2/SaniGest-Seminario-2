import { useLocation, useNavigate } from 'react-router'
import type { FromList } from '@/shared/lib/recordNavigation'

/** "Cancelar" de un alta: vuelve al listado de origen o, si no se llegó desde él, a la pantalla anterior. */
export function useLeaveForm(listPath: string): () => void {
  const navigate = useNavigate()
  const location = useLocation()
  return () => {
    // Si se llegó desde el listado, se vuelve a él (con sus filtros) aunque haya historial de por medio.
    const from = (location.state as Partial<FromList> | null)?.from
    if (typeof from === 'string' && from.startsWith(listPath)) {
      void navigate(from)
      return
    }
    // Sin historial propio (pestaña nueva, enlace directo) se vuelve al inicio.
    const idx = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (idx > 0) void navigate(-1)
    else void navigate('/')
  }
}
