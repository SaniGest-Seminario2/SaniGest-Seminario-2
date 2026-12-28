import type { ReactNode } from 'react'
import styles from './Indicators.module.css'

type IndicatorsProps = {
  /** Sin valor (cargando o con error) se muestra "—". */
  items: readonly { label: string; value: ReactNode }[]
  /** Dos tarjetas dentro de un formulario (`.articulo-rentabilidad`) en vez de las cuatro de un listado. */
  pair?: boolean
}

/** Tarjetas de indicadores de la maqueta (`.cliente-indicadores`). */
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
