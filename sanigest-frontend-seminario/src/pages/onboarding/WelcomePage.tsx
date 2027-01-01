import { useState } from 'react'
import { Navigate } from 'react-router'
import { logout } from '@/services/auth/keycloak'
import { CLIENTS_PATH, clientsOf } from '@/hooks/clients/useClients'
import { InvitationItem, type InvitationNotice } from '@/components/invitations/InvitationItem'
import { usePlatformAccess } from '@/hooks/auth/usePlatformAccess'
import { useGetMyCompaniesQuery, useGetMyInvitationsQuery } from '@/apis/session/sessionApi'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Alert, Button, ChoiceCard, OnboardingLayout, onboardingStyles as s, Spinner } from '@/components/ui'
import { CompanyList } from '@/components/onboarding/CompanyList'

const t = translator('onboarding')
const common = translator('common')
const layout = translator('layout')

/**
 * Home without an active company, and "Mis empresas" from the user menu: enter one's own company or register another.
 * From `pages/onboarding/bienvenida.html`, without "Acceder como asesor" or the demo dashboard (there is no backend).
 *
 * There is no option to "join": the invitation arrives by email. The pending ones are shown, and first: whoever signed
 * up because of one usually gets here from the verification email, in another tab that does not keep the link.
 */
export function WelcomePage() {
  const { data, error, isLoading, refetch } = useGetMyCompaniesQuery()
  const { data: invitations } = useGetMyInvitationsQuery()
  const [notice, setNotice] = useState<InvitationNotice | null>(null)
  const platform = usePlatformAccess() !== 'none'
  const pending = invitations?.length ?? 0
  const companies = (data ?? []).filter((company) => company.membershipStatus === 'ACTIVE')
  const hasCompanies = companies.length > 0

  // A SaniGest account does not register companies: if it has not been invited to any, there is nothing to choose here.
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
