import type { ReactNode } from 'react'
import styles from './details.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type DetailItem = { label: string; value: ReactNode }

function isEmpty(value: ReactNode): boolean {
  return value === null || value === undefined || (typeof value === 'string' && value.trim() === '')
}

/** Grid of label/value pairs (`.sg-details` of the mockup). An empty value is shown as `empty`, "Sin datos". */
export function DetailList({ items, empty = t('noData') }: { items: readonly DetailItem[]; empty?: string }) {
  return (
    <dl className={styles.details}>
      {items.map((item) => (
        <div key={item.label}>
          <dt>{item.label}</dt>
          <dd>{isEmpty(item.value) ? empty : item.value}</dd>
        </div>
      ))}
    </dl>
  )
}
