import { faCircleCheck, faCircleExclamation, faCircleInfo } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import { Icon } from './Icon'
import styles from './ui.module.css'

type AlertProps = { variant?: 'info' | 'success' | 'error'; title?: string; children: ReactNode }

const ICONS = { info: faCircleInfo, success: faCircleCheck, error: faCircleExclamation }

/** Los errores usan `role="alert"` para anunciarse al aparecer; info y éxito, `status` (menos intrusivo). */
export function Alert({ variant = 'info', title, children }: AlertProps) {
  return (
    <div className={`${styles.alert} ${styles[`alert-${variant}`]}`} role={variant === 'error' ? 'alert' : 'status'}>
      <Icon icon={ICONS[variant]} className={styles.alertIcon} />
      <div className={styles.alertBody}>
        {title && <p className={styles['alert-title']}>{title}</p>}
        <div>{children}</div>
      </div>
    </div>
  )
}
