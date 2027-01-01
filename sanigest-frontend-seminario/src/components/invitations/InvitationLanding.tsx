import { useState } from 'react'
import { signIn, type SignInMode } from '@/services/auth/keycloak'
import { translator } from '@/shared/i18n'
import { Alert, AuthLayout, Button } from '@/components/ui'

const t = translator('onboarding')

const FAILED = t('authFailed')

/**
 * First screen when the email's link is opened, before going to Keycloak: whoever has no account must be able to
 * create it without looking for the sign-up on the login page. It is not checked whether the email is already
 * registered, because that would reveal it to anyone.
 */
export function InvitationLanding() {
  const [pending, setPending] = useState<SignInMode | null>(null)
  const [failed, setFailed] = useState(false)

  // If all goes well the browser leaves for Keycloak; `pending` is only cleared when it fails.
  function goToSignIn(mode: SignInMode) {
    setPending(mode)
    setFailed(false)
    signIn(mode).catch(() => {
      setPending(null)
      setFailed(true)
    })
  }

  return (
    <AuthLayout title={t('landingTitle')} subtitle={t('landingSubtitle')}
      actions={<>
        <Button loading={pending === 'register'} disabled={pending !== null} onClick={() => goToSignIn('register')}>{t('createAccount')}</Button>
        <Button variant="secondary" loading={pending === 'login'} disabled={pending !== null} onClick={() => goToSignIn('login')}>
          {t('haveAccount')}
        </Button>
      </>}>
      {failed && <Alert variant="error">{FAILED}</Alert>}
    </AuthLayout>
  )
}
