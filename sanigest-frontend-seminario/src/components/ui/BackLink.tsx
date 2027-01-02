import { faArrowLeft } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { Icon } from './Icon'
import styles from './ui.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Return to the list it came from, above a record's title. It is not printed. */
export function BackLink({ to, children = t('backToList') }: { to: string; children?: ReactNode }) {
  return <Link to={to} className={styles.back}><Icon icon={faArrowLeft} />{children}</Link>
}
