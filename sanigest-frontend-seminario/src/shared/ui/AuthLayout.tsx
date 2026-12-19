import type { ReactNode } from 'react'
import styles from './AuthLayout.module.css'

type AuthLayoutProps = {
  title: string
  subtitle?: string
  children?: ReactNode
  /** Botones al pie (`.sg-actions`); el principal ocupa todo el ancho, como en la maqueta. */
  actions?: ReactNode
}

/** Iconos de los beneficios (en la maqueta, Font Awesome: chart-line, briefcase, shield-halved). */
const BENEFITS: ReadonlyArray<{ label: string; icon: ReactNode }> = [
  { label: 'Control financiero', icon: <path d="M3 3v18h18M7 15l4-4 3 3 6-6" /> },
  { label: 'Gestión administrativa', icon: <path d="M3 8h18v12H3zM8 8V5h8v3M3 13h18" /> },
  { label: 'Gestión de accesos', icon: <path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6zM12 3v18" /> },
]

/**
 * Pantalla dividida de la maqueta (`.sg-auth` de `pages/auth/login.html`): hero de marca a la izquierda y contenido a la
 * derecha. Solo para lo previo a la sesión: invitación recibida, sesión expirada y errores del arranque; el onboarding usa {@link OnboardingLayout}.
 */
export function AuthLayout({ title, subtitle, children, actions }: AuthLayoutProps) {
  return (
    <div className={styles.layout}>
      <aside className={styles.hero} aria-label="SaniGest">
        <div className={styles.brand}>
          <span className={styles.brandIcon} aria-hidden="true">S</span>
          <div>
            <strong>SaniGest</strong>
            <small>POR SANISA</small>
          </div>
        </div>
        <div>
          <h2>Tu negocio, bajo control.</h2>
          <p>Gestiona tus operaciones y toma mejores decisiones desde un solo lugar.</p>
          <ul className={styles.benefits}>
            {BENEFITS.map((b) => (
              <li key={b.label}>
                <svg viewBox="0 0 24 24" aria-hidden="true">{b.icon}</svg>
                <span>{b.label}</span>
              </li>
            ))}
          </ul>
        </div>
        <small>Una solución para empresas dominicanas.</small>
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
