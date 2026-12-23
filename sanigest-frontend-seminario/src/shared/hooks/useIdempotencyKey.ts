import { useRef } from 'react'

/**
 * `Idempotency-Key` de un alta: una clave por formulario, así el doble envío o un reintento tras un 504 no duplican el
 * registro. Solo se renueva si, tras un 400 (`rejected()`), el usuario envía datos distintos: con la misma clave el
 * servidor devolvería el registro de la clave anterior o el mismo rechazo.
 */
export function useIdempotencyKey() {
  const key = useRef<{ value: string; body: string; renewOnChange: boolean }>({ value: crypto.randomUUID(), body: '', renewOnChange: false })
  return {
    /** La clave para enviar `body`. */
    keyFor(body: unknown): string {
      const serialized = JSON.stringify(body)
      if (key.current.renewOnChange && serialized !== key.current.body) key.current.value = crypto.randomUUID()
      key.current.body = serialized
      key.current.renewOnChange = false
      return key.current.value
    },
    /** El servidor rechazó el cuerpo (400): la próxima vez, si cambia, va con clave nueva. */
    rejected(): void {
      key.current.renewOnChange = true
    },
    /** Otro intento (p. ej. tras un 409): el próximo envío va con clave nueva aunque el cuerpo sea igual. */
    renew(): void {
      key.current.value = crypto.randomUUID()
      key.current.renewOnChange = false
    },
  }
}
