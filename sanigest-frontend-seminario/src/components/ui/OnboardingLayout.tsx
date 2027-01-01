import type { ReactNode } from 'react'
import styles from './OnboardingLayout.module.css'

type OnboardingLayoutProps = {
  title: string
  subtitle?: string
  children: ReactNode
}

/**
 * Onboarding screens (`.sg-onboard` of the mockup): brand centered as text and a 780 px column over the gray
 * background. The blue hero of {@link AuthLayout} is left only for the expired session and startup errors.
 */
export function OnboardingLayout({ title, subtitle, children }: OnboardingLayoutProps) {
  return (
    <main className={styles.page}>
      <div className={styles.brand}>SaniGest</div>
      <h1 className={styles.title}>{title}</h1>
      {subtitle && <p className={styles.muted}>{subtitle}</p>}
      {children}
    </main>
  )
}
