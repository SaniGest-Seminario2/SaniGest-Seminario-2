import type { ButtonHTMLAttributes, ReactNode } from 'react'
import styles from './ui.module.css'
import { Spinner } from './Spinner'

type ButtonVariant = 'primary' | 'secondary' | 'link' | 'danger'

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: ButtonVariant
  /** Disables the button and announces the state: it avoids the double submission. */
  loading?: boolean
  loadingText?: string
  block?: boolean
  children: ReactNode
}

export function Button({ variant = 'primary', loading = false, loadingText, block = false, disabled, children,
  className, type = 'button', ...rest }: ButtonProps) {
  const classes = [styles.button, styles[variant], block ? styles.block : '', className ?? ''].filter(Boolean).join(' ')
  return (
    <button {...rest} type={type} data-variant={variant} className={classes} disabled={disabled || loading} aria-busy={loading || undefined}>
      {loading && <Spinner decorative />}
      {loading && loadingText ? loadingText : children}
    </button>
  )
}
