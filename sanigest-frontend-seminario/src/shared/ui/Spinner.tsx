import styles from './ui.module.css'

/** `decorative` dentro de un botón (el botón ya anuncia su estado); si no, se anuncia `label`. */
export function Spinner({ label = 'Cargando…', decorative = false }: { label?: string; decorative?: boolean }) {
  if (decorative) return <span className={styles.spinner} aria-hidden="true" />
  return (
    <div className={styles['spinner-block']} role="status" aria-live="polite">
      <span className={styles.spinner} aria-hidden="true" />
      <span>{label}</span>
    </div>
  )
}
