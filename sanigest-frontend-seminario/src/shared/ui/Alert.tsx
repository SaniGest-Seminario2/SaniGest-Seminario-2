import type { ReactNode } from 'react'
import styles from './ui.module.css'

type AlertProps = { variant?: 'info' | 'success' | 'error'; title?: string; children: ReactNode }

/** Los errores usan `role="alert"` para anunciarse al aparecer; info y éxito, `status` (menos intrusivo). */
export function Alert({ variant = 'info', title, children }: AlertProps) {
  return (
    <div className={`${styles.alert} ${styles[`alert-${variant}`]}`} role={variant === 'error' ? 'alert' : 'status'}>
      {title && <p className={styles['alert-title']}>{title}</p>}
      <div>{children}</div>
    </div>
  )
}
