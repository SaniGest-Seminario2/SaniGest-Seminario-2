import { useEffect, useState } from 'react'
import { useBlocker } from 'react-router'
import { isLeaveConfirmed, registerUnsavedGuard } from '@/shared/lib/unsavedChanges'
import { ConfirmDialog } from '@/shared/ui'

/** Con `when`, pide confirmación antes de salir de la ruta: "Cancelar", el menú, atrás o cambiar de empresa. */
export function UnsavedChangesDialog({ when }: { when: boolean }) {
  const blocker = useBlocker(({ currentLocation, nextLocation }) =>
    when && currentLocation.pathname !== nextLocation.pathname && !isLeaveConfirmed(nextLocation.state))
  // Acción pendiente que no es una navegación (cambiar de empresa).
  const [pending, setPending] = useState<(() => void) | null>(null)

  useEffect(() => {
    if (!when) return
    return registerUnsavedGuard((action) => setPending(() => action))
  }, [when])

  return (
    <ConfirmDialog open={blocker.state === 'blocked' || pending !== null} title="¿Descartar los cambios?" danger
      description={<p>Los datos que escribiste no se guardarán.</p>}
      confirmLabel="Descartar" cancelLabel="Seguir editando"
      onConfirm={() => {
        setPending(null)
        if (pending) pending()
        else blocker.proceed?.()
      }}
      onCancel={() => {
        setPending(null)
        blocker.reset?.()
      }} />
  )
}
