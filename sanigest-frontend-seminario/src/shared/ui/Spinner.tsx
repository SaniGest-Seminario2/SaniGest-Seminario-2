import styles from './ui.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** `decorative` inside a button (the button already announces its state); if not, `label` is announced. */
export function Spinner({ label = t('loading'), decorative = false }: { label?: string; decorative?: boolean }) {
  if (decorative) return <span className={styles.spinner} aria-hidden="true" />
  return (
    <div className={styles['spinner-block']} role="status" aria-live="polite">
      <span className={styles.spinner} aria-hidden="true" />
      <span>{label}</span>
    </div>
  )
}
