import { faChevronRight } from '@fortawesome/free-solid-svg-icons'
import { Link } from 'react-router'
import { Icon } from './Icon'
import styles from './ChoiceCard.module.css'

type ChoiceCardProps = { title: string; description?: string } & ({ to: string; onClick?: never } | { onClick: () => void; to?: never })

/** Opción grande de las pantallas de onboarding. Con `to` es un enlace; con `onClick`, un botón. */
export function ChoiceCard({ title, description, to, onClick }: ChoiceCardProps) {
  const content = (
    <>
      <span className={styles.text}>
        <span className={styles.title}>{title}</span>
        {description && <span className={styles.description}>{description}</span>}
      </span>
      <Icon icon={faChevronRight} className={styles.arrow} />
    </>
  )
  return to !== undefined
    ? <Link className={styles.card} to={to}>{content}</Link>
    : <button type="button" className={styles.card} onClick={onClick}>{content}</button>
}
