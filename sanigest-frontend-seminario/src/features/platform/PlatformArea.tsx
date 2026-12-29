import { faBuilding, faClipboardList, faCreditCard, faTableCellsLarge } from '@fortawesome/free-solid-svg-icons'
import { useEffect } from 'react'
import { Link } from 'react-router'
import { loginWithCode } from '@/features/auth/keycloak'
import { AppLayout } from '@/layouts/AppLayout'
import type { AppModule } from '@/layouts/modules'
import { NotFoundPage } from '@/pages/pages'
import { translator } from '@/shared/i18n'
import { Button } from '@/shared/ui'
import { MessageScreen } from '@/shared/ui/screens'
import { setInPlatform, usePlatformAccess } from './platformAccess'

const t = translator('layout')

const PLATFORM_MODULES: readonly AppModule[] = [
  { to: '/platform/summary', label: t('platformSummary'), icon: faTableCellsLarge },
  { to: '/platform/companies', label: t('platformCompanies'), icon: faBuilding },
  { to: '/platform/subscriptions', label: t('platformSubscriptions'), icon: faCreditCard },
  { to: '/platform/accesses', label: t('platformAccesses'), icon: faClipboardList },
]

/** Panel de los dueños de SaniGest. Sin el rol responde como una dirección que no existe. */
export function PlatformArea() {
  const access = usePlatformAccess()
  useEffect(() => {
    if (access === 'none') return
    setInPlatform(true)
    return () => setInPlatform(false)
  }, [access])

  if (access === 'none') return <NotFoundPage />
  if (access === 'code-required') {
    return (
      <MessageScreen title="Falta el código de verificación"
        message="El panel de plataforma solo se abre con la verificación en dos pasos. Inicia sesión de nuevo y escribe el código de tu teléfono."
        actions={<>
          <Button onClick={() => void loginWithCode()}>Iniciar sesión de nuevo</Button>
          <Link to="/welcome">Volver al inicio</Link>
        </>} />
    )
  }
  return <AppLayout modules={PLATFORM_MODULES} area="platform" />
}
