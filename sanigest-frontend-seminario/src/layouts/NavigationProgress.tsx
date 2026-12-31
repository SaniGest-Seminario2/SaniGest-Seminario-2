import { useAppSelector } from '@/app/hooks'
import { useNavigation } from 'react-router'
import { translator } from '@/shared/i18n'
import styles from './NavigationProgress.module.css'

const t = translator('common')

/** Bar at the top while the next screen or its data arrive. The CSS shows it only if the wait is noticeable. */
export function NavigationProgress() {
  const navigating = useNavigation().state !== 'idle'
  const loading = useAppSelector((state) => Object.values(state.api.queries).some((query) => query?.status === 'pending'))
  if (!navigating && !loading) return null
  return <div className={styles.bar} role="progressbar" aria-label={t('loading')} />
}
