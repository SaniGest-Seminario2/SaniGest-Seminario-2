import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { useSelector, useStore } from 'react-redux'
import { Navigate, useLocation } from 'react-router'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { peekAccountAction } from '@/services/auth/accountAction'
import { selectAuthStatus } from '@/store/slices/authSlice'
import { initAuth, login, logout } from '@/services/auth/keycloak'
import { CLIENTS_PATH, startsInClients } from '@/hooks/clients/useClients'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { readCompanyInUseId, readLastCompanyId, selectCompany } from '@/services/company/lastCompany'
import { useGetMyPermissionsQuery } from '@/apis/company/permissionsApi'
import { InvitationLanding } from '@/components/invitations/InvitationLanding'
import { ACCEPT_PATH, hasPendingInvitation } from '@/services/invitations/pendingInvitation'
import { forgetReturnPath, readReturnPath } from '@/services/auth/returnPath'
import { isInPlatform } from '@/services/auth/platformAccess'
import { usePlatformAccess } from '@/hooks/auth/usePlatformAccess'
import { getErrorMessage } from '@/errors/apiError'
import { AuthLayout, Button, LoadingScreen } from '@/components/ui'
import { useBootstrapMeMutation, useGetMyCompaniesQuery } from '@/apis/session/sessionApi'
import { useApplyLanguage } from '@/hooks/session/useApplyLanguage'
import { switchLanguage } from '@/shared/i18n'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('layout')

/** Routes usable with a session but without an active company: startup does not redirect from them. */
const COMPANY_FREE_PATHS = new Set(['/welcome', '/clients', '/companies/new', '/invitations', '/invitations/accept', '/profile'])

const isCompanyFree = (path: string) => COMPANY_FREE_PATHS.has(path) || path.startsWith('/platform')

/** The destination may carry filters (`?q=`), which are not part of the path. */
const hasArrived = (path: string, destination: string) => path.startsWith(destination.split('?')[0])

const BOOTSTRAP_CONFLICT = t('emailInUse')

type BootState = { status: 'idle' | 'pending' | 'done' } | { status: 'error'; error: unknown }

/**
 * Session startup: Keycloak → profile bootstrap → companies → active company → permissions. Each error has a
 * message and an action (retry or log out); there are no endless waits.
 */
export function SessionGate({ children }: { children: ReactNode }) {
  const store = useStore()
  const dispatch = useAppDispatch()
  const location = useLocation()
  const authStatus = useSelector(selectAuthStatus)
  const companyId = useActiveCompanyId()

  // 0. An invitation's link was just opened: first they choose between creating an account and logging in. Keycloak
  //    always returns to `/`, so after the login it does not repeat.
  const [landing] = useState(() => location.pathname === ACCEPT_PATH && hasPendingInvitation())

  // 1. Keycloak (initAuth is memoized: StrictMode's double mount does not initialize it twice).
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

  // 2. Bootstrap. Its state is local: resetApiState (when choosing a company) deletes the mutations' results.
  const [bootstrapMe] = useBootstrapMeMutation()
  const [boot, setBoot] = useState<BootState>({ status: 'idle' })
  const bootStarted = useRef(false)
  const runBootstrap = useCallback(() => {
    bootStarted.current = true
    setBoot({ status: 'pending' })
    bootstrapMe().unwrap().then(
      (me) => {
        // Another device may have changed the language. On return from Keycloak it is not reloaded: the action's result would be
        // lost.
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

  // 3. Companies and choice of the active one, only once per startup.
  const companies = useGetMyCompaniesQuery(undefined, { skip: boot.status !== 'done' })
  const [decided, setDecided] = useState(false)
  // Destination decided at startup. It is rendered as <Navigate> from here (and not with navigate() in the effect): that
  // way the child routes never get to mount on the original route, where their own redirect (e.g. that of `/`) would
  // win.
  const [redirectTo, setRedirectTo] = useState<string | null>(null)
  // On reaching the destination it is forgotten (adjustment during render, without an effect).
  if (redirectTo !== null && hasArrived(location.pathname, redirectTo)) setRedirectTo(null)
  // Legitimate effect: the decision reads external storage (the tab's company, pending invitation) and dispatches to Redux,
  // so it cannot be calculated during render. It runs only once per startup (`decided`).
  /* eslint-disable react-hooks/set-state-in-effect */
  useEffect(() => {
    if (decided || companies.data === undefined) return
    const active = companies.data.filter((company) => company.membershipStatus === 'ACTIVE')
    const isActive = (id: number | null) => id !== null && active.some((company) => company.companyId === id)
    // Invitation captured before the login (Keycloak always returns to `/`): it goes to accept it without asking for a company.
    const pendingInvitation = hasPendingInvitation()
    // The address this tab was opened with: it is returned to as soon as there is a company to see it with.
    const returnPath = readReturnPath()
    let hasCompany = isActive(companyId)
    if (!hasCompany) {
      const remembered = [readLastCompanyId(), returnPath === null ? null : readCompanyInUseId()].find(isActive) ?? null
      // Not even with a single company is it entered directly: after logging in it is chosen on the welcome page, or in "Mis
      // clientes".
      if (remembered !== null) {
        selectCompany(dispatch, remembered)
        hasCompany = true
      } else if (!pendingInvitation && !isCompanyFree(location.pathname)) {
        setRedirectTo(startsInClients(active) ? CLIENTS_PATH : '/welcome')
      }
    }
    if (pendingInvitation && location.pathname !== ACCEPT_PATH) {
      setRedirectTo(ACCEPT_PATH)
    } else if (peekAccountAction() !== null) {
      // Returns from changing the name or the password in Keycloak. Without an active company, the profile leads to the welcome
      // page.
      setRedirectTo('/profile')
    } else if (returnPath !== null && (hasCompany || isCompanyFree(returnPath.split('?')[0]))) {
      setRedirectTo(returnPath)
    } else if (platform && isInPlatform() && !location.pathname.startsWith('/platform')) {
      setRedirectTo('/platform')
    }
    setDecided(true)
  }, [decided, companies.data, companyId, dispatch, location.pathname, platform])
  /* eslint-enable react-hooks/set-state-in-effect */

  // Only on arrival: changing the language reloads the page, and the address would be lost on the way.
  useEffect(() => {
    if (decided && redirectTo === null) forgetReturnPath()
  }, [decided, redirectTo])

  useApplyLanguage(decided)

  // 4. Permissions of the active company.
  const permissions = useGetMyPermissionsQuery(decided && companyId !== null ? companyId : skipToken)

  // Expired session and startup errors: the split screen of login.html (AuthLayout), not the onboarding one.
  const logoutButton = <Button variant="secondary" onClick={() => void logout()}>{t('signOut')}</Button>

  if (landing) return <InvitationLanding />
  if (authStatus === 'expired') {
    return <AuthLayout title={t('sessionExpired')} subtitle={t('sessionExpiredText')}
      actions={<Button onClick={() => void login()}>{t('signIn')}</Button>} />
  }
  if (auth === 'failed') {
    return <AuthLayout title={t('signInFailed')} subtitle={t('authUnavailable')}
      actions={<Button onClick={() => window.location.reload()}>{common('retry')}</Button>} />
  }
  if (boot.status === 'error') {
    const conflict = getErrorMessage(boot.error, { 409: BOOTSTRAP_CONFLICT }) === BOOTSTRAP_CONFLICT
    return <AuthLayout title={t('accountFailed')} subtitle={getErrorMessage(boot.error, { 409: BOOTSTRAP_CONFLICT })}
      actions={<>{!conflict && <Button onClick={runBootstrap}>{common('retry')}</Button>}{logoutButton}</>} />
  }
  if (boot.status !== 'done') {
    return <LoadingScreen message={t('signingIn')} />
  }
  if (!decided) {
    if (companies.error) {
      return <AuthLayout title={t('companiesFailed')} subtitle={getErrorMessage(companies.error)}
        actions={<><Button onClick={() => void companies.refetch()}>{common('retry')}</Button>{logoutButton}</>} />
    }
    return <LoadingScreen message={t('loadingCompanies')} />
  }
  if (redirectTo !== null && !hasArrived(location.pathname, redirectTo)) {
    return <Navigate to={redirectTo} replace />
  }
  if (companyId !== null && permissions.data?.companyId !== companyId) {
    if (permissions.error) {
      return <AuthLayout title={t('permissionsFailed')} subtitle={getErrorMessage(permissions.error)}
        actions={<><Button onClick={() => void permissions.refetch()}>{common('retry')}</Button>{logoutButton}</>} />
    }
    return <LoadingScreen message={t('loadingPermissions')} />
  }
  return children
}
