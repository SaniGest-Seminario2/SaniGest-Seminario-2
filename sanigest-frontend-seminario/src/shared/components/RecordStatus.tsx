import { getErrorMessage, isApiError } from '@/shared/api'
import { Alert, Button, EmptyState, LinkButton, Panel } from '@/shared/ui'
import styles from './record.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

type RecordStatusProps = {
  /** Error de la consulta del detalle, si lo hubo. */
  error: unknown
  /** "Este cliente no existe o ya no está disponible." */
  notFoundText: string
  listPath: string
  onRetry: () => void
}

const SKELETON_LINES = 8

/** Lo que muestran la ficha y la edición mientras no hay registro: esqueleto, error con "Reintentar" o "no existe". */
export function RecordStatus({ error, notFoundText, listPath, onRetry }: RecordStatusProps) {
  if (isApiError(error) && error.status === 404) return <RecordNotFound text={notFoundText} listPath={listPath} />
  return (
    <Panel as="article" className={styles.panel}>
      {error
        ? (
          <>
            <Alert variant="error">
              <p>{getErrorMessage(error)}</p>
              <Button variant="link" onClick={onRetry}>{t('retry')}</Button>
            </Alert>
            <LinkButton to={listPath}>{t('backToList')}</LinkButton>
          </>
        )
        : (
          <div role="status">
            <span className={styles.srOnly}>{t('loading')}</span>
            <div className={styles.skeleton} aria-hidden="true">
              {Array.from({ length: SKELETON_LINES }, (_, i) => <span key={i} />)}
            </div>
          </div>
        )}
    </Panel>
  )
}

export function RecordNotFound({ text, listPath }: { text: string; listPath: string }) {
  return (
    <Panel as="article" className={styles.panel}>
      <EmptyState title={text} action={<LinkButton to={listPath}>{t('backToList')}</LinkButton>} />
    </Panel>
  )
}
