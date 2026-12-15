import type { ReactNode } from 'react'
import styles from './OnboardingLayout.module.css'

type OnboardingLayoutProps = {
  title: string
  subtitle?: string
  children: ReactNode
}

/**
 * Pantallas de onboarding (`.sg-onboard` de la maqueta): marca centrada como texto y una columna de 780 px sobre el
 * fondo gris. El hero azul de {@link AuthLayout} queda solo para sesión expirada y errores del arranque.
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
