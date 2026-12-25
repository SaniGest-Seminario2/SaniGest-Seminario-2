import { useCallback, useRef, useState } from 'react'

/**
 * Evita el doble envío de un formulario. El candado es síncrono porque el estado cambia en el siguiente render y dos
 * envíos seguidos llegarían a mandar dos peticiones.
 */
export function useSingleSubmit<T>(send: (values: T) => Promise<void>): [submit: (values: T) => Promise<void>, saving: boolean] {
  const locked = useRef(false)
  const [saving, setSaving] = useState(false)
  const submit = useCallback(async (values: T) => {
    if (locked.current) return
    locked.current = true
    setSaving(true)
    try {
      await send(values)
    } finally {
      locked.current = false
      setSaving(false)
    }
  }, [send])
  return [submit, saving]
}
