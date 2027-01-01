import type { ReactNode } from 'react'
import styles from './AuthLayout.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

type AuthLayoutProps = {
  title: string
  subtitle?: string
  children?: ReactNode
  /** Buttons at the bottom (`.sg-actions`); the main one takes the full width, as in the mockup. */
  actions?: ReactNode
}

/** Icons of the benefits (in the mockup, Font Awesome: chart-line, briefcase, shield-halved). */
const BENEFITS: ReadonlyArray<{ label: string; icon: ReactNode }> = [
  { label: t('benefitFinance'), icon: <path d="M3 3v18h18M7 15l4-4 3 3 6-6" /> },
  { label: t('benefitAdmin'), icon: <path d="M3 8h18v12H3zM8 8V5h8v3M3 13h18" /> },
  { label: t('benefitAccess'), icon: <path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6zM12 3v18" /> },
]

/**
 * The mockup's split screen (`.sg-auth` of `pages/auth/login.html`): brand hero on the left and content on the right. Only for what comes before the
 * session: received invitation, expired session and startup errors; onboarding uses {@link OnboardingLayout}.
 */
export function AuthLayout({ title, subtitle, children, actions }: AuthLayoutProps) {
  return (
    <div className={styles.layout}>
      <aside className={styles.hero} aria-label="SaniGest">
        <div className={styles.brand}>
          <span className={styles.brandIcon} aria-hidden="true">S</span>
          <div>
            <strong>SaniGest</strong>
            <small>{t('bySanisa')}</small>
          </div>
        </div>
        <div>
          <h2>{t('heroTitle')}</h2>
          <p>{t('heroText')}</p>
          <ul className={styles.benefits}>
            {BENEFITS.map((right) => (
              <li key={right.label}>
                <svg viewBox="0 0 24 24" aria-hidden="true">{right.icon}</svg>
                <span>{right.label}</span>
              </li>
            ))}
          </ul>
        </div>
        <small>{t('heroFooter')}</small>
      </aside>
      <main className={styles.content}>
        <div className={styles.inner}>
          <h1>{title}</h1>
          {subtitle && <p className={styles.subtitle}>{subtitle}</p>}
          {children}
          {actions && <div className={styles.actions}>{actions}</div>}
        </div>
      </main>
    </div>
  )
}
