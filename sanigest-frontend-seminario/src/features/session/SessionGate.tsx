import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router'
import { useAppDispatch, useAppSelector, useAppStore } from '@/app/hooks'
import { peekAccountAction } from '@/features/auth/accountAction'
import { selectAuthStatus } from '@/features/auth/authSlice'
import { initAuth, login, logout } from '@/features/auth/keycloak'
import { CLIENTS_PATH, startsInClients } from '@/features/clients/model/useClients'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { readLastCompanyId, selectCompany } from '@/features/company/lastCompany'
import { useGetMyPermissionsQuery } from '@/features/company/permissionsApi'
import { InvitationLanding } from '@/features/invitations/InvitationLanding'
import { ACCEPT_PATH, hasPendingInvitation } from '@/features/invitations/pendingInvitation'
import { isInPlatform, usePlatformAccess } from '@/features/platform/platformAccess'
import { getErrorMessage } from '@/shared/api'
import { AuthLayout, Button, LoadingScreen } from '@/shared/ui'
import { useBootstrapMeMutation, useGetMyCompaniesQuery } from './sessionApi'
import { switchLanguage } from '@/shared/i18n'

/** Rutas usables con sesión pero sin empresa activa: el arranque no redirige desde ellas. */
const COMPANY_FREE_PATHS = new Set(['/welcome', '/clients', '/companies/new', '/invitations', '/invitations/accept', '/profile'])

const isCompanyFree = (path: string) => COMPANY_FREE_PATHS.has(path) || path.startsWith('/platform')

const BOOTSTRAP_CONFLICT = 'Tu correo ya está asociado a otra cuenta. Contacta al administrador.'

type BootState = { status: 'idle' | 'pending' | 'done' } | { status: 'error'; error: unknown }

/**
 * Arranque de sesión: Keycloak → bootstrap del perfil → empresas → empresa activa → permisos. Cada error tiene un
 * mensaje y una acción (reintentar o cerrar sesión); no hay esperas infinitas.
 */
export function SessionGate({ children }: { children: ReactNode }) {
  const store = useAppStore()
  const dispatch = useAppDispatch()
  const location = useLocation()
  const authStatus = useAppSelector(selectAuthStatus)
  const companyId = useAppSelector(selectActiveCompanyId)

  // 0. Recién abierto el enlace de una invitación: primero elige entre crear cuenta e iniciar sesión. Keycloak vuelve
  // siempre a `/`, así que tras el login no se repite.
  const [landing] = useState(() => location.pathname === ACCEPT_PATH && hasPendingInvitation())

  // 1. Keycloak (initAuth está memorizado: el doble montaje de StrictMode no inicializa dos veces).
  const [auth, setAuth] = useState<'pending' | 'done' | 'failed'>('pending')
  useEffect(() => {
    if (landing) return
    let active = true
    initAuth(store).then(
      (ok) => active && setAuth(ok ? 'done' : 'failed'),
      () => active && setAuth('failed'),
    )
    return () => { active = false }
  }, [store, landing])

  // 2. Bootstrap. Su estado es local: resetApiState (al elegir empresa) borra los resultados de mutaciones.
  const [bootstrapMe] = useBootstrapMeMutation()
  const [boot, setBoot] = useState<BootState>({ status: 'idle' })
  const bootStarted = useRef(false)
  const runBootstrap = useCallback(() => {
    bootStarted.current = true
    setBoot({ status: 'pending' })
    bootstrapMe().unwrap().then(
      (me) => {
        // Otro dispositivo pudo cambiar el idioma. Al volver de Keycloak no se recarga: se perdería el resultado de la acción.
        if (peekAccountAction() === null && switchLanguage(me.locale)) return
        setBoot({ status: 'done' })
      },
      (error: unknown) => setBoot({ status: 'error', error }),
    )
  }, [bootstrapMe])
  useEffect(() => {
    if (auth === 'done' && !bootStarted.current) runBootstrap()
  }, [auth, runBootstrap])

  const platform = usePlatformAccess() !== 'none'

  // 3. Empresas y elección de la activa, una sola vez por arranque.
  const companies = useGetMyCompaniesQuery(undefined, { skip: boot.status !== 'done' })
  const [decided, setDecided] = useState(false)
  // Destino decidido en el arranque. Se renderiza como <Navigate> desde aquí (y no con navigate() en el efecto): así las
  // rutas hijas no llegan a montarse en la ruta original, donde su propia redirección (p. ej. la de `/`) ganaría.
  const [redirectTo, setRedirectTo] = useState<string | null>(null)
  // Al llegar al destino se olvida (ajuste durante el render, sin efecto).
  if (redirectTo !== null && location.pathname.startsWith(redirectTo)) setRedirectTo(null)
  // Efecto legítimo: la decisión lee almacenamiento externo (empresa de la pestaña, invitación pendiente) y despacha a Redux,
  // así que no puede calcularse durante el render. Se ejecuta una sola vez por arranque (`decided`).
  /* eslint-disable react-hooks/set-state-in-effect */
  useEffect(() => {
    if (decided || companies.data === undefined) return
    const active = companies.data.filter((c) => c.membershipStatus === 'ACTIVE')
    const isActive = (id: number | null) => id !== null && active.some((c) => c.companyId === id)
    // Invitación capturada antes del login (Keycloak siempre vuelve a `/`): se va a aceptarla sin pedir empresa.
    const pendingInvitation = hasPendingInvitation()
    if (!isActive(companyId)) {
      const remembered = readLastCompanyId()
      // Ni siquiera con una sola empresa se entra directo: tras iniciar sesión se elige en la bienvenida, o en "Mis clientes".
      if (isActive(remembered)) {
        selectCompany(dispatch, remembered as number)
      } else if (!pendingInvitation && !isCompanyFree(location.pathname)) {
        setRedirectTo(startsInClients(active) ? CLIENTS_PATH : '/welcome')
      }
    }
    if (pendingInvitation && location.pathname !== ACCEPT_PATH) {
      setRedirectTo(ACCEPT_PATH)
    } else if (peekAccountAction() !== null) {
      // Vuelve de cambiar el nombre o la contraseña en Keycloak. Sin empresa activa, el perfil lleva a la bienvenida.
      setRedirectTo('/profile')
    } else if (platform && isInPlatform() && !location.pathname.startsWith('/platform')) {
      setRedirectTo('/platform')
    }
    setDecided(true)
  }, [decided, companies.data, companyId, dispatch, location.pathname, platform])
  /* eslint-enable react-hooks/set-state-in-effect */

  // 4. Permisos de la empresa activa.
  const permissions = useGetMyPermissionsQuery(decided && companyId !== null ? companyId : skipToken)

  // Sesión expirada y errores del arranque: pantalla dividida de login.html (AuthLayout), no la de onboarding.
  const logoutButton = <Button variant="secondary" onClick={() => void logout()}>Cerrar sesión</Button>

  if (landing) return <InvitationLanding />
  if (authStatus === 'expired') {
    return <AuthLayout title="Tu sesión expiró" subtitle="Inicia sesión nuevamente para continuar."
      actions={<Button onClick={() => void login()}>Iniciar sesión</Button>} />
  }
  if (auth === 'failed') {
    return <AuthLayout title="No se pudo iniciar sesión" subtitle="No fue posible conectar con el servicio de autenticación."
      actions={<Button onClick={() => window.location.reload()}>Reintentar</Button>} />
  }
  if (boot.status === 'error') {
    const conflict = getErrorMessage(boot.error, { 409: BOOTSTRAP_CONFLICT }) === BOOTSTRAP_CONFLICT
    return <AuthLayout title="No se pudo preparar tu cuenta" subtitle={getErrorMessage(boot.error, { 409: BOOTSTRAP_CONFLICT })}
      actions={<>{!conflict && <Button onClick={runBootstrap}>Reintentar</Button>}{logoutButton}</>} />
  }
  if (boot.status !== 'done') {
    return <LoadingScreen message="Iniciando sesión…" />
  }
  if (!decided) {
    if (companies.error) {
      return <AuthLayout title="No se pudieron cargar tus empresas" subtitle={getErrorMessage(companies.error)}
        actions={<><Button onClick={() => void companies.refetch()}>Reintentar</Button>{logoutButton}</>} />
    }
    return <LoadingScreen message="Cargando tus empresas…" />
  }
  if (redirectTo !== null && !location.pathname.startsWith(redirectTo)) {
    return <Navigate to={redirectTo} replace />
  }
  if (companyId !== null && permissions.data?.companyId !== companyId) {
    if (permissions.error) {
      return <AuthLayout title="No se pudieron cargar tus permisos" subtitle={getErrorMessage(permissions.error)}
        actions={<><Button onClick={() => void permissions.refetch()}>Reintentar</Button>{logoutButton}</>} />
    }
    return <LoadingScreen message="Cargando permisos…" />
  }
  return children
}
