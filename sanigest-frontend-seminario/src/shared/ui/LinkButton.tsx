import { Link, type LinkProps } from 'react-router'
import styles from './ui.module.css'

type LinkButtonProps = LinkProps & { variant?: 'primary' | 'secondary' }

/** Enlace con aspecto de botón (`<a class="btn-secondary">` de la maqueta): navega, no ejecuta acciones. */
export function LinkButton({ variant = 'secondary', className, ...rest }: LinkButtonProps) {
  return <Link {...rest} data-variant={variant} className={[styles.button, styles[variant], className].filter(Boolean).join(' ')} />
}
