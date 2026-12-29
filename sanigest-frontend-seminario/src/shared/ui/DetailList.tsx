import type { ReactNode } from 'react'
import styles from './details.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type DetailItem = { label: string; value: ReactNode }

function isEmpty(value: ReactNode): boolean {
  return value === null || value === undefined || (typeof value === 'string' && value.trim() === '')
}

/** Cuadrícula de pares etiqueta/valor (`.sg-details` de la maqueta). Un valor vacío se muestra como "Sin datos". */
export function DetailList({ items }: { items: readonly DetailItem[] }) {
  return (
    <dl className={styles.details}>
      {items.map((item) => (
        <div key={item.label}>
          <dt>{item.label}</dt>
          <dd>{isEmpty(item.value) ? t('noData') : item.value}</dd>
        </div>
      ))}
    </dl>
  )
}
