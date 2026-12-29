import { useState } from 'react'
import { Navigate } from 'react-router'
import { logout } from '@/features/auth/keycloak'
import { CLIENTS_PATH, clientsOf } from '@/features/clients/model/useClients'
import { InvitationItem, type InvitationNotice } from '@/features/invitations/InvitationItem'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { useGetMyCompaniesQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { Alert, Button, ChoiceCard, OnboardingLayout, onboardingStyles as s, Spinner } from '@/shared/ui'
import { CompanyList } from './CompanyList'

const t = translator('onboarding')
const common = translator('common')
const layout = translator('layout')

/**
 * Inicio sin empresa activa, y "Mis empresas" desde el menú de usuario: entrar a una empresa propia o registrar otra.
 * De `pages/onboarding/bienvenida.html`, sin "Acceder como asesor" ni el dashboard de demostración (no hay backend).
 *
 * No hay opción de "unirse": la invitación llega por correo. Las pendientes sí se muestran, y primero: quien se registró
 * por una suele llegar aquí desde el correo de verificación, en otra pestaña que no conserva el enlace.
 */
export function WelcomePage() {
  const { data, error, isLoading, refetch } = useGetMyCompaniesQuery()
  const { data: invitations } = useGetMyInvitationsQuery()
  const [notice, setNotice] = useState<InvitationNotice | null>(null)
  const platform = usePlatformAccess() !== 'none'
  const pending = invitations?.length ?? 0
  const companies = (data ?? []).filter((c) => c.membershipStatus === 'ACTIVE')
  const hasCompanies = companies.length > 0

  // Una cuenta de SaniGest no registra empresas: si no la han invitado a ninguna, aquí no hay nada que elegir.
  if (platform && data && invitations && !hasCompanies && pending === 0 && !notice) return <Navigate to="/platform" replace />

  return (
    <OnboardingLayout title={t('welcome')}
      subtitle={hasCompanies ? t('chooseCompany') : platform ? undefined : t('registerToStart')}>
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      {pending > 0 && (
        <Alert variant="info">
          {common('pendingInvitations', { count: pending })}
        </Alert>
      )}
      {invitations?.map((invitation) => (
        <InvitationItem key={invitation.invitationId} invitation={invitation} onResult={setNotice} />
      ))}
      {isLoading && <Spinner label={t('loadingCompanies')} />}
      {error && (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      )}
      {clientsOf(data).length > 0 && (
        <ChoiceCard to={CLIENTS_PATH} title={layout('myClients')} description={common('clientsDescription')} />
      )}
      {hasCompanies && <CompanyList companies={companies} />}
      {!isLoading && (
        <nav aria-label={t('homeOptions')}>
          {platform
            ? <ChoiceCard to="/platform" title={layout('platformPanel')} description={t('platformText')} />
            : <ChoiceCard to="/companies/new" title={hasCompanies ? t('registerAnother') : t('registerMine')}
                description={t('registerText')} />}
        </nav>
      )}
      <Button variant="secondary" className={s.link} onClick={() => void logout()}>{layout('signOut')}</Button>
    </OnboardingLayout>
  )
}
