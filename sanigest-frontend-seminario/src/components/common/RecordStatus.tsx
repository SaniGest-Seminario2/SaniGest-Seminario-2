import { getErrorMessage, isApiError } from '@/errors/apiError'
import { Alert, Button, EmptyState, LinkButton, Panel } from '@/components/ui'
import styles from './record.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

type RecordStatusProps = {
  /** Error of the detail's query, if there was one. */
  error: unknown
  /** "Este cliente no existe o ya no está disponible." */
  notFoundText: string
  listPath: string
  onRetry: () => void
}

const SKELETON_LINES = 8

/** What the record and the edit show while there is no record: skeleton, error with "Reintentar" or "does not exist". */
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
              {Array.from({ length: SKELETON_LINES }, (_, index) => <span key={index} />)}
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
