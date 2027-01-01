import type { ReactNode } from 'react'
import { translator } from '@/shared/i18n'
import { ErrorBoundary } from '@/components/common/ErrorBoundary'
import { Button, Panel } from '@/components/ui'
import styles from './Dashboard.module.css'

const common = translator('common')
const t = translator('dashboard')

/** Dashboard card: title, subtitle and actions. */
export function Card({ title, subtitle, actions, children }: { title: string; subtitle?: string; actions?: ReactNode; children: ReactNode }) {
  return (
    <Panel className={styles.card}>
      <div className={styles.cardHead}>
        <div>
          <h2>{title}</h2>
          {subtitle && <p className={styles.subtitle}>{subtitle}</p>}
        </div>
        {actions}
      </div>
      {children}
    </Panel>
  )
}

/** If the card fails while rendering, the rest of the dashboard stays. */
export function CardBoundary({ children }: { children: ReactNode }) {
  return <ErrorBoundary fallback={<Panel className={styles.card}><p className={styles.empty}>{t('cardFailed')}</p></Panel>}>{children}</ErrorBoundary>
}

/** A card's failure: it is reported inside it and the rest of the dashboard stays visible. */
export function CardError({ children, onRetry }: { children: ReactNode; onRetry: () => void }) {
  return <p className={styles.empty}>{children} <Button variant="link" onClick={onRetry}>{common('retry')}</Button></p>
}
