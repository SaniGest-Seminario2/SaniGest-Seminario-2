import type { ToastState } from '@/hooks/common/useToast'
import { translator } from '@/shared/i18n'
import styles from './Toast.module.css'

const t = translator('common')

/** The notice of `useToast`. The region is always present, so that a screen reader announces it with `role="status"`. */
export function Toast({ message, onClose }: ToastState) {
  return (
    <div className={styles.region} role="status" aria-live="polite">
      {message && (
        <div className={styles.toast}>
          <span>{message}</span>
          <button type="button" aria-label={t('closeNotice')} onClick={onClose}>×</button>
        </div>
      )}
    </div>
  )
}
