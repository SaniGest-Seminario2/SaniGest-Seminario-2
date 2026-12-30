import type { ReactNode } from 'react'
import styles from './Indicators.module.css'

type IndicatorsProps = {
  /** Without a value (loading or with an error) "—" is shown. */
  items: readonly { label: string; value: ReactNode }[]
  /** Two cards inside a form (`.articulo-rentabilidad`) instead of a list's four. */
  pair?: boolean
}

/** The mockup's indicator cards (`.cliente-indicadores`). */
export function Indicators({ items, pair = false }: IndicatorsProps) {
  return (
    <div className={pair ? `${styles.summary} ${styles.pair}` : styles.summary}>
      {items.map(({ label, value }) => (
        <div key={label}>
          <small>{label}</small>
          <strong>{value ?? <span className={styles.pending}>—</span>}</strong>
        </div>
      ))}
    </div>
  )
}
