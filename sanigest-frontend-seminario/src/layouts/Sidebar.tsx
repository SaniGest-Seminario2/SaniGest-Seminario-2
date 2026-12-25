import type { ReactNode } from 'react'
import { config } from '@fortawesome/fontawesome-svg-core'
import '@fortawesome/fontawesome-svg-core/styles.css'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { Link, useLocation } from 'react-router'
import { useAnyPermission, usePermission } from '@/features/company/usePermission'
import { useDashboardAccess } from '@/features/dashboard/model/dashboardAccess'
import type { AppModule } from './modules'
import styles from './AppLayout.module.css'

// El CSS de Font Awesome entra con el bundle (import de arriba): sin <style> inyectado en tiempo de ejecución.
config.autoAddCss = false

type SidebarProps = { id: string; modules: readonly AppModule[]; open: boolean; onNavigate: () => void; home?: string }

/** Solo muestra los módulos permitidos; el backend sigue siendo la autoridad. */
export function Sidebar({ id, modules, open, onNavigate, home: fixedHome }: SidebarProps) {
  const { pathname } = useLocation()
  // Sin acceso al Dashboard, `/` lleva a la primera pantalla permitida.
  const companyHome = useDashboardAccess().canRead ? '/dashboard' : '/'
  const home = fixedHome ?? companyHome
  return (
    <aside id={id} className={open ? `${styles.sidebar} ${styles.sidebarOpen}` : styles.sidebar} aria-label="Menú principal">
      <Link to={home} className={styles.brand} onClick={onNavigate}>
        {/* Rombo: el cuadrado va girado 45° y la letra, −45°, para que se lea derecha. */}
        <span className={styles.brandIcon} aria-hidden="true"><span className={styles.brandLetter}>S</span></span>
        <span><strong>SaniGest</strong><small>POR SANISA</small></span>
      </Link>
      <nav aria-label="Módulos" className={styles.nav}>
        <VisibleModules modules={modules}>
          {(visible) => {
            const active = activeModule(visible, pathname)
            return visible.map((module) => (
              <ModuleLink key={module.to} module={module} active={module === active} onNavigate={onNavigate} />
            ))
          }}
        </VisibleModules>
      </nav>
      {/* Marca del proveedor del sistema (no la empresa activa): texto fijo, como en la maqueta. */}
      <div className={styles.sidebarFooter}>
        <span className={styles.avatarSmall} aria-hidden="true">SA</span>
        <span><strong>SANISA</strong><small>Administración &amp; Consultoría</small></span>
      </div>
    </aside>
  )
}

function matches(to: string, pathname: string): boolean {
  return pathname === to || pathname.startsWith(`${to}/`)
}

/** Activo por prefijo; si varios coinciden (`/customers` y `/customers/new`), gana el más específico. */
function activeModule(visible: readonly AppModule[], pathname: string): AppModule | undefined {
  return visible
    .filter((m) => matches(m.to, pathname))
    .reduce<AppModule | undefined>((best, m) => (best && best.to.length >= m.to.length ? best : m), undefined)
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

type VisibleModulesProps = {
  modules: readonly AppModule[]
  children: (visible: readonly AppModule[]) => ReactNode
  index?: number
  acc?: readonly AppModule[]
}

/**
 * Resuelve qué módulos se ven: un componente por módulo (cada uno con sus hooks), encadenados, y entrega la
 * lista final. Así el resaltado puede comparar entre módulos visibles sin efectos ni estado.
 */
function VisibleModules({ modules, children, index = 0, acc = [] }: VisibleModulesProps) {
  if (index >= modules.length) return <>{children(acc)}</>
  return <ModuleVisibility key={modules[index].to} modules={modules} index={index} acc={acc}>{children}</ModuleVisibility>
}

function ModuleVisibility({ modules, index, acc, children }: Required<VisibleModulesProps>) {
  const module = modules[index]
  const visible = useCanSee(module)
  return (
    <VisibleModules modules={modules} index={index + 1} acc={visible ? [...acc, module] : acc}>{children}</VisibleModules>
  )
}

function ModuleLink({ module, active, onNavigate }: { module: AppModule; active: boolean; onNavigate: () => void }) {
  return (
    <Link to={module.to} className={active ? `${styles.navLink} ${styles.active}` : styles.navLink}
      aria-current={active ? 'page' : undefined} onClick={onNavigate}>
      {module.icon && <span className={styles.navIcon}><FontAwesomeIcon icon={module.icon} aria-hidden="true" /></span>}
      {module.label}
    </Link>
  )
}
