import { useState } from 'react'
import { signIn, type SignInMode } from '@/features/auth/keycloak'
import { translator } from '@/shared/i18n'
import { Alert, AuthLayout, Button } from '@/shared/ui'

const t = translator('onboarding')

const FAILED = t('authFailed')

/**
 * Primera pantalla al abrir el enlace del correo, antes de ir a Keycloak: quien no tiene cuenta debe poder crearla sin
 * buscar el registro en el login. No se consulta si el correo ya está registrado, porque lo revelaría a cualquiera.
 */
export function InvitationLanding() {
  const [pending, setPending] = useState<SignInMode | null>(null)
  const [failed, setFailed] = useState(false)

  // Si todo va bien el navegador sale hacia Keycloak; `pending` solo se limpia cuando falla.
  function go(mode: SignInMode) {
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
        <Button loading={pending === 'register'} disabled={pending !== null} onClick={() => go('register')}>{t('createAccount')}</Button>
        <Button variant="secondary" loading={pending === 'login'} disabled={pending !== null} onClick={() => go('login')}>
          {t('haveAccount')}
        </Button>
      </>}>
      {failed && <Alert variant="error">{FAILED}</Alert>}
    </AuthLayout>
  )
}
