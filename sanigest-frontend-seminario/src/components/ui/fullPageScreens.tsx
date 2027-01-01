import type { ReactNode } from 'react'
import { FormActions } from './FormActions'
import { Panel } from './Panel'
import { Spinner } from './Spinner'
import styles from './screens.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Startup status screens (loading, error, expired session). */

export function LoadingScreen({ message = t('loading') }: { message?: string }) {
  return (
    <main className={styles.screen}>
      <Spinner label={message} />
    </main>
  )
}

export function MessageScreen({ title, message, actions }: { title: string; message: string; actions?: ReactNode }) {
  return (
    <main className={styles.screen}>
      <Panel className={styles.card}>
        <h1>{title}</h1>
        <p>{message}</p>
        {actions && <FormActions>{actions}</FormActions>}
      </Panel>
    </main>
  )
}
