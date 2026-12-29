import { faArrowLeft } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { Icon } from './Icon'
import styles from './ui.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Regreso al listado de origen, encima del título de una ficha. No se imprime. */
export function BackLink({ to, children = t('backToList') }: { to: string; children?: ReactNode }) {
  return <Link to={to} className={styles.back}><Icon icon={faArrowLeft} />{children}</Link>
}
