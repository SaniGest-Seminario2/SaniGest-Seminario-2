import { useCallback, useRef, useState } from 'react'

/**
 * Avoids the double submission of a form. The lock is synchronous because the state changes on the next render and
 * two submissions in a row would get to send two requests.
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
