import { NavLink } from 'react-router'
import { useAnyPermission, usePermission } from '@/features/company/usePermission'
import type { AppModule } from './modules'
import styles from './AppLayout.module.css'

type SidebarProps = { id: string; modules: readonly AppModule[]; open: boolean; onNavigate: () => void }

/** Solo muestra los módulos permitidos; el backend sigue siendo la autoridad. */
export function Sidebar({ id, modules, open, onNavigate }: SidebarProps) {
  return (
    <aside id={id} className={open ? `${styles.sidebar} ${styles.sidebarOpen}` : styles.sidebar} aria-label="Menú principal">
      <NavLink to="/" className={styles.brand} onClick={onNavigate}>
        <span className={styles.brandIcon} aria-hidden="true">S</span>
        <span><strong>SaniGest</strong><small>POR SANISA</small></span>
      </NavLink>
      <nav aria-label="Módulos" className={styles.nav}>
        {modules.map((module) => <ModuleLink key={module.to} module={module} onNavigate={onNavigate} />)}
      </nav>
    </aside>
  )
}

function useCanSee(module: AppModule): boolean {
  // Ambos hooks se llaman siempre (reglas de hooks); se usa el que corresponda.
  const single = usePermission(module.permission ? [module.permission] : [])
  const any = useAnyPermission(module.anyOf ?? [])
  // El hook propio no cambia entre renders del mismo módulo (las listas de módulos son constantes).
  const visible = module.useVisible?.() ?? true
  if (module.useVisible) return visible
  if (module.permission) return single
  if (module.anyOf) return any
  return true
}

function ModuleLink({ module, onNavigate }: { module: AppModule; onNavigate: () => void }) {
  if (!useCanSee(module)) return null
  return (
    <NavLink to={module.to} className={({ isActive }) => (isActive ? `${styles.navLink} ${styles.active}` : styles.navLink)}
      onClick={onNavigate}>
      {module.icon && <span className={styles.navIcon} aria-hidden="true">{module.icon}</span>}
      {module.label}
    </NavLink>
  )
}

