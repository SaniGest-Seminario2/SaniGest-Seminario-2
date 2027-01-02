import { faChevronDown } from '@fortawesome/free-solid-svg-icons'
import { useId, useState, type ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import { useDashboardAccess } from '@/hooks/access/dashboardAccess'
import { Icon } from '@/components/ui'
import { GROUP_ICONS, type AppModule } from './modules'
import { useCanSee } from './useCanSee'
import styles from './AppLayout.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('layout')

type SidebarProps = { id: string; modules: readonly AppModule[]; open: boolean; onNavigate: () => void; home?: string }

/** It only shows the allowed modules; the backend is still the authority. */
export function Sidebar({ id, modules, open, onNavigate, home: fixedHome }: SidebarProps) {
  // Without access to the Dashboard, `/` leads to the first allowed screen.
  const companyHome = useDashboardAccess().canRead ? '/dashboard' : '/'
  const home = fixedHome ?? companyHome
  return (
    <aside id={id} className={open ? `${styles.sidebar} ${styles.sidebarOpen}` : styles.sidebar} aria-label={t('mainMenu')}>
      <Link to={home} className={styles.brand} onClick={onNavigate}>
        {/* Diamond: the square is rotated 45° and the letter, −45°, so that it reads straight. */}
        <span className={styles.brandIcon} aria-hidden="true"><span className={styles.brandLetter}>S</span></span>
        <span><strong>SaniGest</strong><small>{common('bySanisa')}</small></span>
      </Link>
      <nav aria-label={t('modules')} className={styles.nav}>
        <VisibleModules modules={modules}>
          {(visible) => <SidebarMenu visible={visible} onNavigate={onNavigate} />}
        </VisibleModules>
      </nav>
      {/* Brand of the system's provider (not the active company): fixed text, as in the mockup. */}
      <div className={styles.sidebarFooter}>
        <span className={styles.avatarSmall} aria-hidden="true">SA</span>
        <span><strong>SANISA</strong><small>{t('providerTagline')}</small></span>
      </div>
    </aside>
  )
}

type MenuGroup = { title: string | undefined; items: AppModule[] }

/** Joins the consecutive modules of the same group; a group without visible modules does not appear. */
function groupsOf(visible: readonly AppModule[]): MenuGroup[] {
  const groups: MenuGroup[] = []
  for (const module of visible) {
    const last = groups.at(-1)
    if (last && last.title === module.group) last.items.push(module)
    else groups.push({ title: module.group, items: [module] })
  }
  return groups
}

/** One section open at a time: that of the current screen, until another one is opened. Going to another screen starts over. */
function SidebarMenu({ visible, onNavigate }: { visible: readonly AppModule[]; onNavigate: () => void }) {
  const { pathname } = useLocation()
  const [choice, setChoice] = useState<{ pathname: string; title: string | null } | null>(null)
  const active = activeModule(visible, pathname)
  const open = choice?.pathname === pathname ? choice.title : active?.group
  return groupsOf(visible).map(({ title, items }) => {
    const links = items.map((module) => <ModuleLink key={module.to} module={module} active={module === active} onNavigate={onNavigate} />)
    if (title === undefined || items.length === 1) return <div key={items[0].to} className={styles.navGroup}>{links}</div>
    return (
      <ModuleGroup key={title} title={title} open={open === title} current={active?.group === title}
        onToggle={() => setChoice({ pathname, title: open === title ? null : title })}>
        {links}
      </ModuleGroup>
    )
  })
}

type ModuleGroupProps = { title: string; open: boolean; current: boolean; onToggle: () => void; children: ReactNode }

/** Closed, the section of the current screen is still marked. */
function ModuleGroup({ title, open, current, onToggle, children }: ModuleGroupProps) {
  const id = useId()
  return (
    <div className={styles.navGroup}>
      <button type="button" className={current && !open ? `${styles.navLink} ${styles.active}` : styles.navLink} aria-expanded={open}
        aria-controls={id} onClick={onToggle}>
        <span className={styles.navIcon}>{GROUP_ICONS[title] && <Icon icon={GROUP_ICONS[title]} />}</span>
        {title}
        <Icon icon={faChevronDown} className={open ? `${styles.navChevron} ${styles.navChevronOpen}` : styles.navChevron} />
      </button>
      {/* Closed it stays in the page, so that its height can change little by little, but nobody reaches it. */}
      <div className={open ? `${styles.navFold} ${styles.navFoldOpen}` : styles.navFold} aria-hidden={!open} inert={!open}>
        <div className={styles.navClip}>
          <div id={id} role="group" aria-label={title} className={styles.navItems}>{children}</div>
        </div>
      </div>
    </div>
  )
}

function matchesRoute(to: string, pathname: string): boolean {
  return pathname === to || pathname.startsWith(`${to}/`)
}

/** Active by prefix; if several match (`/customers` and `/customers/new`), the most specific one wins. */
function activeModule(visible: readonly AppModule[], pathname: string): AppModule | undefined {
  return visible
    .filter((appModule) => matchesRoute(appModule.to, pathname))
    .reduce<AppModule | undefined>((best, appModule) => (best && best.to.length >= appModule.to.length ? best : appModule), undefined)
}

type VisibleModulesProps = {
  modules: readonly AppModule[]
  children: (visible: readonly AppModule[]) => ReactNode
  index?: number
  acc?: readonly AppModule[]
}

/**
 * Resolves which modules are seen: one component per module (each with its hooks), chained, and hands over
 * the final list. That way the highlighting can compare among visible modules without effects or state.
 */
function VisibleModules({ modules, children, index = 0, acc: appModules = [] }: VisibleModulesProps) {
  if (index >= modules.length) return <>{children(appModules)}</>
  return <ModuleVisibility key={modules[index].to} modules={modules} index={index} acc={appModules}>{children}</ModuleVisibility>
}

function ModuleVisibility({ modules, index, acc: appModules, children }: Required<VisibleModulesProps>) {
  const module = modules[index]
  const visible = useCanSee(module)
  return (
    <VisibleModules modules={modules} index={index + 1} acc={visible ? [...appModules, module] : appModules}>{children}</VisibleModules>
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
