import type { IconDefinition } from '@fortawesome/fontawesome-svg-core'
import {
  faArrowRightFromBracket, faBars, faBriefcase, faBuilding, faChevronDown, faChevronRight, faTableCellsLarge, faUser,
} from '@fortawesome/free-solid-svg-icons'
import { useEffect, useId, useRef, useState, type ReactNode, type Ref } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { Assistant } from '@/components/assistant/Assistant'
import { logout } from '@/services/auth/keycloak'
import { CLIENTS_PATH, useHasClients } from '@/hooks/clients/useClients'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { selectCompany } from '@/services/company/lastCompany'
import { useRole } from '@/hooks/company/usePermission'
import { usePlatformAccess } from '@/hooks/auth/usePlatformAccess'
import { useGetMeQuery, useGetMyCompaniesQuery } from '@/apis/session/sessionApi'
import { ROLE_LABELS } from '@/types/membership'
import { ErrorBoundary } from '@/components/common/ErrorBoundary'
import { recordListPath } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED, runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import { Icon } from '@/components/ui'
import type { LayoutArea } from './AppLayout'
import { breadcrumbsOf } from './breadcrumbs'
import type { AppModule } from './modules'
import { useCanSee } from './useCanSee'
import styles from './AppLayout.module.css'
import { translator } from '@/shared/i18n'

const t = translator('layout')

type HeaderProps = {
  modules: readonly AppModule[]
  sidebarId: string
  menuOpen: boolean
  onToggleMenu: () => void
  /** The layout returns the focus to this button when the menu closes (Escape or backdrop). */
  menuButtonRef?: Ref<HTMLButtonElement>
  area?: LayoutArea
}

/** The mockup's top bar (`components/header.js`), without the bell: there is no notifications backend. */
export function Header({ modules, sidebarId, menuOpen, onToggleMenu, menuButtonRef, area = 'company' }: HeaderProps) {
  const { pathname } = useLocation()
  const current = modules.find((module) => pathname === module.to || pathname.startsWith(`${module.to}/`))
  return (
    <header className={styles.topbar}>
      <div className={styles.topLeft}>
        <button ref={menuButtonRef} type="button" className={styles.menuButton} aria-expanded={menuOpen}
          aria-controls={sidebarId} aria-label={t('menu')} onClick={onToggleMenu}>
          <Icon icon={faBars} />
        </button>
        <Breadcrumbs module={current} pathname={pathname} />
      </div>
      <div className={styles.topActions}>
        {area === 'company' && <><ErrorBoundary fallback={null}><Assistant /></ErrorBoundary><CompanySelector /></>}
        <UserMenu area={area} />
      </div>
    </header>
  )
}

/** Current module and screen. They also give the browser tab its name. */
function Breadcrumbs({ module, pathname }: { module: AppModule | undefined; pathname: string }) {
  const crumbs = module ? breadcrumbsOf(pathname, module.to) : []
  const fallback = pathname === '/profile' ? t('profile') : 'SaniGest'
  const title = [...new Set([crumbs.at(-1)?.label, module?.label ?? fallback, 'SaniGest'])].filter(Boolean).join(' · ')
  useEffect(() => {
    document.title = title
    return () => { document.title = 'SaniGest' }
  }, [title])

  return (
    <nav aria-label={t('path')} className={styles.breadcrumbs}>
      {module?.icon && <span className={styles.breadcrumbIcon}><Icon icon={module.icon} /></span>}
      <ol>
        <li>
          {!module ? <strong aria-current="page">{fallback}</strong>
            : crumbs.length === 0 ? <strong aria-current="page">{module.label}</strong>
              : <ModuleCrumb key={module.to} module={module} />}
        </li>
        {crumbs.map(({ label, to }) => (
          <li key={label}>
            <Icon icon={faChevronRight} className={styles.breadcrumbSeparator} />
            {to ? <Link to={to}>{label}</Link> : <strong aria-current="page">{label}</strong>}
          </li>
        ))}
      </ol>
    </nav>
  )
}

/** Without permission for the module (e.g. whoever can only register customers) it is text: the link would lead to "Sin acceso". */
function ModuleCrumb({ module }: { module: AppModule }) {
  return useCanSee(module) ? <Link to={module.to}>{module.label}</Link> : <span>{module.label}</span>
}

function CompanySelector() {
  const { data } = useGetMyCompaniesQuery()
  const companyId = useActiveCompanyId()
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const companies = (data ?? []).filter((company) => company.membershipStatus === 'ACTIVE')
  if (companies.length === 0) return null
  return (
    <label className={styles.company}>
      <Icon icon={faBuilding} />
      <select aria-label={t('company')} title={t('company')} value={companyId ?? ''} onChange={(event) => {
        const next = Number(event.target.value)
        if (Number.isInteger(next) && next > 0 && next !== companyId) {
          // Changing company empties the cache (resetApiState): it returns to the home page so as not to stay on
          // a screen of the previous company; from a record or an edit, to its list. If there are unsaved changes
          // it asks before changing, and canceling leaves the company as it was.
          runAfterUnsavedCheck(() => {
            selectCompany(dispatch, next)
            navigate(recordListPath(pathname) ?? '/', { state: LEAVE_CONFIRMED })
          })
        }
      }}>
        {companyId === null && <option value="" disabled>{t('chooseCompany')}</option>}
        {companies.map((company) => <option key={company.companyId} value={company.companyId}>{company.companyName}</option>)}
      </select>
    </label>
  )
}

function initials(first: string | undefined, last: string | undefined): string {
  const value = `${first?.trim()[0] ?? ''}${last?.trim()[0] ?? ''}`.toUpperCase()
  return value || '?'
}

function UserMenu({ area }: { area: LayoutArea }) {
  const { data: me } = useGetMeQuery()
  const role = useRole()
  const platform = usePlatformAccess() !== 'none'
  // A SaniGest account only has companies if it was invited to any.
  const { data: companies } = useGetMyCompaniesQuery(undefined, { skip: !platform })
  const showCompanies = !platform || (companies?.length ?? 0) > 0
  const hasClients = useHasClients()
  const position = area === 'platform' ? t('platform') : area === 'clients' ? ROLE_LABELS.ACCOUNTANT : role && ROLE_LABELS[role]
  const [open, setOpen] = useState(false)
  const containerRef = useRef<HTMLDivElement>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const menuId = useId()

  useEffect(() => {
    if (!open) return
    function onPointerDown(event: PointerEvent) {
      if (!containerRef.current?.contains(event.target as Node)) setOpen(false)
    }
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setOpen(false)
        buttonRef.current?.focus()
      }
    }
    document.addEventListener('pointerdown', onPointerDown)
    document.addEventListener('keydown', onKeyDown)
    return () => {
      document.removeEventListener('pointerdown', onPointerDown)
      document.removeEventListener('keydown', onKeyDown)
    }
  }, [open])

  const close = () => setOpen(false)
  const fullName = me ? `${me.firstName} ${me.lastName}`.trim() : ''
  return (
    <div className={styles.userMenu} ref={containerRef}>
      <button ref={buttonRef} type="button" className={styles.user} aria-expanded={open} aria-controls={menuId}
        aria-label={fullName ? t('userMenuOf', { name: fullName }) : t('userMenu')} onClick={() => setOpen((previous) => !previous)}>
        <span className={styles.avatar} aria-hidden="true">{initials(me?.firstName, me?.lastName)}</span>
        <span className={styles.userName}>
          <strong>{fullName || t('myAccount')}</strong>
          {position && <small>{position}</small>}
        </span>
        <Icon icon={faChevronDown} className={styles.userChevron} />
      </button>
      {open && (
        <div id={menuId} className={styles.menu}>
          <div className={styles.menuInfo}>
            <strong>{fullName || t('myAccount')}</strong>
            {me?.email && <><br /><small>{me.email}</small></>}
          </div>
          {hasClients && area !== 'clients' && <MenuLink to={CLIENTS_PATH} icon={faBriefcase} onNavigate={close}>{t('myClients')}</MenuLink>}
          {showCompanies && <MenuLink to="/welcome" icon={faBuilding} onNavigate={close}>{t('myCompanies')}</MenuLink>}
          {area === 'company' && <MenuLink to="/profile" icon={faUser} onNavigate={close}>{t('profile')}</MenuLink>}
          {area === 'company' && platform && <MenuLink to="/platform" icon={faTableCellsLarge} onNavigate={close}>{t('platformPanel')}</MenuLink>}
          <button type="button" className={`${styles.menuItem} ${styles.menuLogout}`} onClick={() => void logout()}>
            <Icon icon={faArrowRightFromBracket} />{t('signOut')}
          </button>
        </div>
      )}
    </div>
  )
}

function MenuLink({ to, icon, onNavigate, children }: { to: string; icon: IconDefinition; onNavigate: () => void; children: ReactNode }) {
  return <Link className={styles.menuItem} to={to} onClick={onNavigate}><Icon icon={icon} />{children}</Link>
}
