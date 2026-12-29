import type { ReactNode } from 'react'
import { Actions } from './Actions'
import { Panel } from './Panel'
import { Spinner } from './Spinner'
import styles from './screens.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Pantallas de estado del arranque (carga, error, sesión expirada). */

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
        {actions && <Actions>{actions}</Actions>}
      </Panel>
    </main>
  )
}
