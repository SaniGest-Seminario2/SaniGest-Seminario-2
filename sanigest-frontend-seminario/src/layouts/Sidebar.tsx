import { useId, type ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import { useDashboardAccess } from '@/features/dashboard/model/dashboardAccess'
import { Icon } from '@/shared/ui'
import type { AppModule } from './modules'
import { useCanSee } from './useCanSee'
import styles from './AppLayout.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('layout')

type SidebarProps = { id: string; modules: readonly AppModule[]; open: boolean; onNavigate: () => void; home?: string }

/** Solo muestra los módulos permitidos; el backend sigue siendo la autoridad. */
export function Sidebar({ id, modules, open, onNavigate, home: fixedHome }: SidebarProps) {
  const { pathname } = useLocation()
  // Sin acceso al Dashboard, `/` lleva a la primera pantalla permitida.
  const companyHome = useDashboardAccess().canRead ? '/dashboard' : '/'
  const home = fixedHome ?? companyHome
  return (
    <aside id={id} className={open ? `${styles.sidebar} ${styles.sidebarOpen}` : styles.sidebar} aria-label={t('mainMenu')}>
      <Link to={home} className={styles.brand} onClick={onNavigate}>
        {/* Rombo: el cuadrado va girado 45° y la letra, −45°, para que se lea derecha. */}
        <span className={styles.brandIcon} aria-hidden="true"><span className={styles.brandLetter}>S</span></span>
        <span><strong>SaniGest</strong><small>{common('bySanisa')}</small></span>
      </Link>
      <nav aria-label={t('modules')} className={styles.nav}>
        <VisibleModules modules={modules}>
          {(visible) => {
            const active = activeModule(visible, pathname)
            return groupsOf(visible).map(({ title, items }) => (
              <ModuleGroup key={title ?? items[0].to} title={title}>
                {items.map((module) => (
                  <ModuleLink key={module.to} module={module} active={module === active} onNavigate={onNavigate} />
                ))}
              </ModuleGroup>
            ))
          }}
        </VisibleModules>
      </nav>
      {/* Marca del proveedor del sistema (no la empresa activa): texto fijo, como en la maqueta. */}
      <div className={styles.sidebarFooter}>
        <span className={styles.avatarSmall} aria-hidden="true">SA</span>
        <span><strong>SANISA</strong><small>{t('providerTagline')}</small></span>
      </div>
    </aside>
  )
}

type Group = { title: string | undefined; items: AppModule[] }

/** Junta los módulos seguidos de un mismo grupo; un grupo sin módulos visibles no aparece. */
function groupsOf(visible: readonly AppModule[]): Group[] {
  const groups: Group[] = []
  for (const module of visible) {
    const last = groups.at(-1)
    if (last && last.title === module.group) last.items.push(module)
    else groups.push({ title: module.group, items: [module] })
  }
  return groups
}

function ModuleGroup({ title, children }: { title: string | undefined; children: ReactNode }) {
  const id = useId()
  if (!title) return <div className={styles.navGroup}>{children}</div>
  return (
    <div className={styles.navGroup} role="group" aria-labelledby={id}>
      <span id={id} className={styles.navTitle}>{title}</span>
      {children}
    </div>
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
      {module.icon && <span className={styles.navIcon}><Icon icon={module.icon} /></span>}
      {module.label}
    </Link>
  )
}
