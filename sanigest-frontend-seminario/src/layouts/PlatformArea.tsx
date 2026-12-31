import { faBuilding, faClipboardList, faCreditCard, faTableCellsLarge } from '@fortawesome/free-solid-svg-icons'
import { useEffect } from 'react'
import { Link } from 'react-router'
import { loginWithCode } from '@/features/auth/keycloak'
import { setInPlatform, usePlatformAccess } from '@/features/auth/platformAccess'
import { AppLayout } from './AppLayout'
import type { AppModule } from './modules'
import { NotFoundPage } from '@/shared/components/StatusPages'
import { translator } from '@/shared/i18n'
import { Button } from '@/shared/ui'
import { MessageScreen } from '@/shared/ui/screens'

const t = translator('platform')
const layout = translator('layout')

const PLATFORM_MODULES: readonly AppModule[] = [
  { to: '/platform/summary', label: layout('platformSummary'), icon: faTableCellsLarge },
  { to: '/platform/companies', label: layout('platformCompanies'), icon: faBuilding },
  { to: '/platform/subscriptions', label: layout('platformSubscriptions'), icon: faCreditCard },
  { to: '/platform/accesses', label: layout('platformAccesses'), icon: faClipboardList },
]

/** SaniGest owners' panel. Without the role it answers like an address that does not exist. */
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
      <MessageScreen title={t('codeTitle')}
        message={t('codeText')}
        actions={<>
          <Button onClick={() => void loginWithCode()}>{t('signInAgain')}</Button>
          <Link to="/welcome">{t('backHome')}</Link>
        </>} />
    )
  }
  return <AppLayout modules={PLATFORM_MODULES} area="platform" />
}
