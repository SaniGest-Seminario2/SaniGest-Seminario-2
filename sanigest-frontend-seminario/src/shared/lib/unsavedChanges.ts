/**
 * Puente entre el formulario con cambios sin guardar (`UnsavedChangesDialog`) y las acciones que abandonan la pantalla
 * sin ser solo una navegación, como cambiar de empresa.
 */
type Guard = (action: () => void) => void

let guard: Guard | null = null

/** Registra el aviso mientras haya cambios; devuelve la función que lo retira. */
export function registerUnsavedGuard(next: Guard): () => void {
  guard = next
  return () => {
    if (guard === next) guard = null
  }
}

/** Ejecuta `action` ya, o tras confirmar que se descartan los cambios si hay alguno sin guardar. */
export function runAfterUnsavedCheck(action: () => void): void {
  if (guard) guard(action)
  else action()
}

/** Estado de una navegación que no debe volver a preguntar: ya se confirmó, o los cambios se acaban de guardar. */
export const LEAVE_CONFIRMED = { leaveConfirmed: true } as const

export function isLeaveConfirmed(state: unknown): boolean {
  return (state as { leaveConfirmed?: unknown } | null)?.leaveConfirmed === true
}
