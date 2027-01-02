import { useSelector } from 'react-redux'
import { useNavigation } from 'react-router'
import { baseApi } from '@/apis/client'
import { translator } from '@/shared/i18n'
import styles from './NavigationProgress.module.css'

const t = translator('common')

const selectIsLoading = (state: { api: ReturnType<typeof baseApi.reducer> }) =>
  Object.values(state.api.queries).some((query) => query?.status === 'pending')

/** Bar at the top while the next screen or its data arrive. The CSS shows it only if the wait is noticeable. */
export function NavigationProgress() {
  const navigating = useNavigation().state !== 'idle'
  const loading = useSelector(selectIsLoading)
  if (!navigating && !loading) return null
  return <div className={styles.bar} role="progressbar" aria-label={t('loading')} />
}
