import { Link, type LinkProps } from 'react-router'
import styles from './ui.module.css'

type LinkButtonProps = LinkProps & { variant?: 'primary' | 'secondary' }

/** Link that looks like a button (`<a class="btn-secondary">` of the mockup): it navigates, it does not run actions. */
export function LinkButton({ variant = 'secondary', className, ...rest }: LinkButtonProps) {
  return <Link {...rest} data-variant={variant} className={[styles.button, styles[variant], className].filter(Boolean).join(' ')} />
}
