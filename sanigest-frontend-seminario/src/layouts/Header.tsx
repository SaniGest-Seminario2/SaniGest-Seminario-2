import { faBars, faBuilding } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { useEffect, useId, useRef, useState, type Ref } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { useAppDispatch, useAppSelector } from '@/app/hooks'
import { Assistant } from '@/features/assistant/Assistant'
import { logout } from '@/features/auth/keycloak'
import { CLIENTS_PATH, useHasClients } from '@/features/clients/model/useClients'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { selectCompany } from '@/features/company/lastCompany'
import { useRole } from '@/features/company/usePermission'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { useGetMeQuery, useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { ROLE_LABELS } from '@/shared/types/session'
import { recordListPath } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED, runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import type { LayoutArea } from './AppLayout'
import type { AppModule } from './modules'
import styles from './AppLayout.module.css'

type HeaderProps = {
  modules: readonly AppModule[]
  sidebarId: string
  menuOpen: boolean
  onToggleMenu: () => void
  /** El layout devuelve el foco a este botón al cerrar el menú (Escape o fondo). */
  menuButtonRef?: Ref<HTMLButtonElement>
  area?: LayoutArea
}

/** Barra superior de la maqueta (`components/header.js`), sin campana: no hay backend de notificaciones. */
export function Header({ modules, sidebarId, menuOpen, onToggleMenu, menuButtonRef, area = 'company' }: HeaderProps) {
  const { pathname } = useLocation()
  const current = modules.find((m) => pathname === m.to || pathname.startsWith(`${m.to}/`))
  return (
    <header className={styles.topbar}>
      <div className={styles.topLeft}>
        <button ref={menuButtonRef} type="button" className={styles.menuButton} aria-expanded={menuOpen}
          aria-controls={sidebarId} aria-label="Menú" onClick={onToggleMenu}>
          <FontAwesomeIcon icon={faBars} aria-hidden="true" />
        </button>
        <div className={styles.current}>
          <small>MÓDULO ACTUAL</small>
          <strong>{current?.label ?? 'SaniGest'}</strong>
        </div>
      </div>
      <div className={styles.topActions}>
        {area === 'company' && <><Assistant /><CompanySelector /></>}
        <UserMenu area={area} />
      </div>
    </header>
  )
}

function CompanySelector() {
  const { data } = useGetMyCompaniesQuery()
  const companyId = useAppSelector(selectActiveCompanyId)
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const companies = (data ?? []).filter((c) => c.membershipStatus === 'ACTIVE')
  if (companies.length === 0) return null
  return (
    <label className={styles.company}>
      <FontAwesomeIcon icon={faBuilding} aria-hidden="true" />
      <select aria-label="Empresa" title="Empresa" value={companyId ?? ''} onChange={(event) => {
        const next = Number(event.target.value)
        if (Number.isInteger(next) && next > 0 && next !== companyId) {
          // Cambiar de empresa vacía la caché (resetApiState): se vuelve al inicio para no quedar en una pantalla
          // de la empresa anterior; desde una ficha o una edición, a su listado. Si hay cambios sin guardar se
          // pregunta antes de cambiar, y cancelar deja la empresa como estaba.
          runAfterUnsavedCheck(() => {
            selectCompany(dispatch, next)
            navigate(recordListPath(pathname) ?? '/', { state: LEAVE_CONFIRMED })
          })
        }
      }}>
        {companyId === null && <option value="" disabled>Elige una empresa</option>}
        {companies.map((c) => <option key={c.companyId} value={c.companyId}>{c.companyName}</option>)}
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
  // Una cuenta de SaniGest solo tiene empresas si la invitaron a alguna.
  const { data: companies } = useGetMyCompaniesQuery(undefined, { skip: !platform })
  const showCompanies = !platform || (companies?.length ?? 0) > 0
  const hasClients = useHasClients()
  const position = area === 'platform' ? 'Plataforma' : area === 'clients' ? ROLE_LABELS.ACCOUNTANT : role && ROLE_LABELS[role]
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

  const fullName = me ? `${me.firstName} ${me.lastName}`.trim() : ''
  return (
    <div className={styles.userMenu} ref={containerRef}>
      <button ref={buttonRef} type="button" className={styles.user} aria-expanded={open} aria-controls={menuId}
        aria-label={`Menú de usuario${fullName ? `: ${fullName}` : ''}`} onClick={() => setOpen((v) => !v)}>
        <span className={styles.avatar} aria-hidden="true">{initials(me?.firstName, me?.lastName)}</span>
        <span>
          <strong>{fullName || 'Mi cuenta'}</strong>
          {position && <small>{position}</small>}
        </span>
      </button>
      {open && (
        <div id={menuId} className={styles.menu}>
          <div className={styles.menuInfo}>
            <strong>{fullName || 'Mi cuenta'}</strong>
            {me?.email && <><br /><small>{me.email}</small></>}
          </div>
          {hasClients && area !== 'clients' && <Link className={styles.menuItem} to={CLIENTS_PATH} onClick={() => setOpen(false)}>Mis clientes</Link>}
          {showCompanies && <Link className={styles.menuItem} to="/welcome" onClick={() => setOpen(false)}>Mis empresas</Link>}
          {area === 'company' && <Link className={styles.menuItem} to="/profile" onClick={() => setOpen(false)}>Mi perfil</Link>}
          {area === 'company' && platform && (
            <Link className={styles.menuItem} to="/platform" onClick={() => setOpen(false)}>Panel de plataforma</Link>
          )}
          <button type="button" className={styles.menuItem} onClick={() => void logout()}>Cerrar sesión</button>
        </div>
      )}
    </div>
  )
}
