import { useCallback, useEffect, useState } from 'react'

export const TOAST_MS = 6000

/** What `components/common/Toast` paints. */
export type ToastState = { message: string | null; onClose: () => void }

/** Brief notice of a finished action (e.g. "Cobro REC-000016 registrado"): it goes away on its own after {@link TOAST_MS}. */
export function useToast(): [toast: ToastState, show: (message: string) => void] {
  const [message, setMessage] = useState<string | null>(null)
  useEffect(() => {
    if (message === null) return
    const id = setTimeout(() => setMessage(null), TOAST_MS)
    return () => clearTimeout(id)
  }, [message])
  const showToast = useCallback((text: string) => setMessage(text), [])
  return [{ message, onClose: () => setMessage(null) }, showToast]
}
