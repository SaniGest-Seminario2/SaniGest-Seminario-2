import { faChevronRight } from '@fortawesome/free-solid-svg-icons'
import { Link } from 'react-router'
import { Icon } from './Icon'
import styles from './ChoiceCard.module.css'

type ChoiceCardProps = { title: string; description?: string } & ({ to: string; onClick?: never } | { onClick: () => void; to?: never })

/** Large option of the onboarding screens. With `to` it is a link; with `onClick`, a button. */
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
