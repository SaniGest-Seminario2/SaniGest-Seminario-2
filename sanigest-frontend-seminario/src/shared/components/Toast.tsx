import { useCallback, useEffect, useState, type ReactNode } from 'react'
import styles from './Toast.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export const TOAST_MS = 6000

/**
 * Aviso breve de una acción terminada (p. ej. "Cobro REC-000016 registrado"). Se anuncia con `role="status"` y se
 * quita solo a los {@link TOAST_MS} o con la ×. Devuelve el elemento a pintar y la función que lo muestra.
 */
export function useToast(): [toast: ReactNode, show: (message: string) => void] {
  const [message, setMessage] = useState<string | null>(null)
  useEffect(() => {
    if (message === null) return
    const id = setTimeout(() => setMessage(null), TOAST_MS)
    return () => clearTimeout(id)
  }, [message])
  const show = useCallback((text: string) => setMessage(text), [])
  const toast = (
    <div className={styles.region} role="status" aria-live="polite">
      {message && (
        <div className={styles.toast}>
          <span>{message}</span>
          <button type="button" aria-label={t('closeNotice')} onClick={() => setMessage(null)}>×</button>
        </div>
      )}
    </div>
  )
  return [toast, show]
}
